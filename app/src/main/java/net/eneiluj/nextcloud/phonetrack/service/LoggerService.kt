/*
 * Copyright (c) 2017 Bartek Fabiszewski
 * http://www.fabiszewski.net
 *
 * This file is part of μlogger-android.
 * Licensed under GPL, either version 3, or any later.
 * See <http://www.gnu.org/licenses/>
 */

package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.BuildConfig
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.android.activity.PreferencesActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.util.CorrectingLocation
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Logs the enabled jobs' positions to the database and asks for them to be uploaded.
 *
 * Everything that touches the jobs or the database runs on one thread, the logging thread:
 * location fixes, commands from [onStartCommand], the power saver, airplane mode and battery
 * receivers, significant-motion triggers and time-outs. The main thread only starts and stops
 * the service and posts work to [handler], so the job state needs no locking and the database
 * is never read on the main thread.
 *
 * GPS and the network are asked for positions once, for all jobs together: they're on while any
 * job looks for one, and each position goes to every job that's looking, which keeps it or not
 * by its own settings. Impossible jumps are left out for all of them ([JumpFilter]).
 * [LookSchedule] decides when each job looks; one alarm wakes the service for the next.
 */
class LoggerService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var db: PhoneTrackSQLiteOpenHelper
    private lateinit var locManager: LocationManager
    private lateinit var alarmManager: AlarmManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationBuilder: NotificationCompat.Builder

    // logging thread only
    private val jobs = HashMap<Long, DBLogjob>()
    private val workers = LinkedHashMap<Long, LogjobWorker>()
    private val schedule = LookSchedule()
    private val jumpFilter = JumpFilter()
    /** The position [jumpFilter] judged last, and whether it was a jump: each is judged once for all jobs. */
    private var judged: Pair<CorrectingLocation, Boolean>? = null
    /** The providers being asked for positions. */
    private val providersOn = HashSet<String>()
    private val nextLook by lazy {
        val intent = Intent(this, LoggerService::class.java).putExtra(GET_NEXT_POINT, true)
        PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }
    private var useGps = true
    private var useNet = true
    /** Commands that arrive while [start] sets everything up are already covered by it. */
    private var firstRun = true

    private var receiversRegistered = false

    override fun onCreate() {
        if (DEBUG) SystemLogger.d(TAG, "onCreate")
        db = PhoneTrackSQLiteOpenHelper.getInstance(applicationContext)
        locManager = getSystemService(LOCATION_SERVICE) as LocationManager
        alarmManager = getSystemService(ALARM_SERVICE) as AlarmManager
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        thread = HandlerThread("LoggerThread").also { it.start() }
        handler = Handler(thread.looper)

        // Android wants the notification right away; its counts come from the logging thread
        if (!startLocationForeground(buildNotification())) {
            stopSelf()
            return
        }
        battery = batteryLevelOnce()
        registerReceivers()
        handler.post(::start)
    }

    /** Loads the enabled jobs and asks for their positions (logging thread). */
    private fun start() {
        // send positions left over from before
        if (db.locationNotSyncedCount > 0) UploadWorker.request(applicationContext)

        val enabled = db.logjobs.filter { it.isEnabled }
        if (enabled.isEmpty()) {
            if (DEBUG) SystemLogger.d(TAG, "start: stop because no logjob enabled")
            stopSelf()
            return
        }
        for (job in enabled) addJob(job)
        updatePreferences(null)
        for (job in enabled) workers[job.id]?.let { look(it) }
        update()
        updateNotificationContent()
        running = true
        sendBroadcast(BROADCAST_LOCATION_STARTED)
    }

    /**
     * Puts the service in the foreground as a location service.
     *
     * Continuous tracking must use the "location" foreground service type: "dataSync" is
     * limited to 6 hours per day from Android 15 and cannot be started at boot. Android refuses
     * a location foreground service when no location permission is granted (SecurityException)
     * or when the app may not start one from the background (IllegalStateException); both are
     * caught so the app does not crash.
     */
    @SuppressLint("InlinedApi") // the type is ignored before Android 10
    private fun startLocationForeground(notification: Notification): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (e: SecurityException) {
        SystemLogger.e(TAG, "Could not start location foreground service: $e")
        false
    } catch (e: IllegalStateException) {
        SystemLogger.e(TAG, "Could not start location foreground service: $e")
        false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (::handler.isInitialized) handler.post { handleCommand(intent) }
        return START_STICKY
    }

    private fun handleCommand(intent: Intent?) {
        if (!running) return
        val logjobsUpdated = intent?.getBooleanExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, false) == true
        val providersUpdated = intent?.getBooleanExtra(PreferencesActivity.UPDATED_PROVIDERS, false) == true
        val updateNotification = intent?.getBooleanExtra(UPDATE_NOTIFICATION, false) == true
        val getNextPoint = intent?.getBooleanExtra(GET_NEXT_POINT, false) == true
        when {
            logjobsUpdated -> {
                // the service was just started for this job: start() already did it all
                if (firstRun) {
                    if (DEBUG) SystemLogger.d(TAG, "onStartCommand: updated logjob but firstrun so nothing")
                } else {
                    if (DEBUG) SystemLogger.d(TAG, "onStartCommand: updated logjob")
                    handleLogjobUpdated(intent.getLongExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, 0))
                }
            }
            providersUpdated -> {
                if (DEBUG) SystemLogger.d(TAG, "onStartCommand: updated providers")
                updatePreferences(intent.getStringExtra(PreferencesActivity.UPDATED_PROVIDERS_VALUE))
                for (worker in workers.values) {
                    worker.stop()
                    look(worker)
                }
                update()
            }
            updateNotification -> updateNotificationContent()
            getNextPoint -> {
                for ((worker, from) in schedule.ready(workers.values, SystemClock.elapsedRealtime())) look(worker, from)
                update()
            }
            else -> if (DEBUG) SystemLogger.d(TAG, "onStartCommand: start without parameter")
        }
        firstRun = false
    }

    /** The user changed a job: restart its updates, or stop the service when none is left. */
    private fun handleLogjobUpdated(jobId: Long) {
        updateLogjob(jobId)
        val worker = workers[jobId]
        if (worker != null) {
            if (running) lookNow(worker)
        } else if (jobs.isEmpty()) {
            stopSelf()
        }
        update()
    }

    private fun updateAllActiveLogjobs() {
        for (job in db.logjobs) if (job.isEnabled) handleLogjobUpdated(job.id)
    }

    /** The settings hold the job back: Battery Saver (not for a job started by SMS) or airplane mode. */
    private fun heldBack(jobId: Long): Boolean {
        val respectAirplane = PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(getString(R.string.pref_key_offline_mode_awareness), false)
        return BatterySaver.holdsBack(this, jobId) || (respectAirplane && SupportUtil.isAirplaneModeOn(this))
    }

    private fun canAccessLocation(): Boolean {
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            // only exists from Android 10
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        return needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun providerExists(provider: String) = provider in locManager.allProviders

    /** Rereads which providers to use ([value] is the new setting, or null to read it). */
    private fun updatePreferences(value: String?) {
        val providers = value ?: PreferenceManager.getDefaultSharedPreferences(this)
            .getString(getString(R.string.pref_key_providers), "1")
        useGps = providers in setOf("1", "3", "5", "7") && providerExists(LocationManager.GPS_PROVIDER)
        useNet = providers in setOf("2", "3", "6", "7") && providerExists(LocationManager.NETWORK_PROVIDER)
        if (DEBUG) SystemLogger.d(TAG, "update prefs $providers, gps : $useGps, net : $useNet]")
    }

    private fun addJob(job: DBLogjob) {
        jobs[job.id] = job
        workers[job.id] = newWorker(job)
    }

    private fun newWorker(job: DBLogjob): LogjobWorker = when {
        job.useSignificantMotion -> SignificantMotionWorker(job)
        job.keepGpsOnBetweenFixes -> ClassicGpsOnWorker(job)
        else -> ClassicWorker(job)
    }

    /** A job was added, changed, disabled or deleted: brings the state in line with the database. */
    private fun updateLogjob(jobId: Long) {
        val job = db.getLogjob(jobId)
        workers[jobId]?.stop()
        if (job != null && job.isEnabled) {
            addJob(job)
        } else {
            jobs.remove(jobId)
            workers.remove(jobId)
        }
    }

    /** Has a job look between beats, along with those that are nearly due. */
    private fun lookNow(worker: LogjobWorker) {
        val now = SystemClock.elapsedRealtime()
        val others = schedule.nearlyDue(workers.values - worker, now)
        look(worker, now)
        for ((other, from) in others) look(other, from)
    }

    /** Has a job look for a position; its next interval counts [from] this time. Call [update] after. */
    private fun look(worker: LogjobWorker, from: Long = SystemClock.elapsedRealtime()) {
        val jobId = worker.job.id
        SystemLogger.d(TAG, "look for a position for job $jobId")
        if (heldBack(jobId)) {
            // the receivers ask again when Battery Saver or airplane mode changes
            SystemLogger.d(TAG, "job $jobId held back by Battery Saver or airplane mode")
            worker.stopLooking()
            return
        }
        if (!canAccessLocation()) {
            sendBroadcast(BROADCAST_LOCATION_PERMISSION_DENIED)
            if (DEBUG) SystemLogger.d(TAG, "Location permission denied")
            worker.stopLooking()
            return
        }
        val any = wantedProviders().any(locManager::isProviderEnabled)
        if (!any) {
            sendBroadcast(BROADCAST_LOCATION_DISABLED)
            if (DEBUG) SystemLogger.d(TAG, "No available location updates")
        }
        // without a provider it waits for one to be turned on, however long that takes
        worker.startLooking(from, withTimeout = any)
    }

    private fun wantedProviders() = buildList {
        if (useNet) add(LocationManager.NETWORK_PROVIDER)
        if (useGps) add(LocationManager.GPS_PROVIDER)
    }

    /** After any change: the providers are on while a job looks, and the alarm rings for the next look. */
    @Suppress("MissingPermission") // no job looks without it, see look()
    private fun update() {
        val wanted = if (workers.values.any { it.lookingSince != null }) wantedProviders() else emptyList()
        for (provider in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            val listener = if (provider == LocationManager.GPS_PROVIDER) gpsListener else networkListener
            if (provider in wanted && providersOn.add(provider)) {
                SystemLogger.d(TAG, "$provider on")
                locManager.requestLocationUpdates(provider, 1000, 0f, listener, thread.looper)
            } else if (provider !in wanted && providersOn.remove(provider)) {
                SystemLogger.d(TAG, "$provider off")
                locManager.removeUpdates(listener)
            }
        }
        setAlarm(schedule.nextWake(workers.values, SystemClock.elapsedRealtime()))
    }

    private fun setAlarm(at: Long?) {
        alarmManager.cancel(nextLook)
        if (at == null) return
        SystemLogger.d(TAG, "next look in ${(at - SystemClock.elapsedRealtime()) / 1000.0} s")
        if (SupportUtil.isDozing(this)) {
            // only invoked once per 15 minutes in doze mode
            SystemLogger.d(TAG, "Device is dozing, using infrequent alarm")
            // exact alarms need "Alarms & reminders" from Android 12 (off by default from 14);
            // without it the inexact one still fires while dozing, a little later
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, nextLook)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, nextLook)
            }
        } else {
            alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, nextLook)
        }
    }

    override fun onDestroy() {
        if (DEBUG) SystemLogger.d(TAG, "onDestroy")
        val wasRunning = running
        running = false
        notificationManager.cancel(NOTIFICATION_ID)
        if (receiversRegistered) {
            unregisterReceiver(batteryReceiver)
            unregisterReceiver(powerSaverReceiver)
            unregisterReceiver(airplaneModeReceiver)
            receiversRegistered = false
        }
        if (::handler.isInitialized) {
            // the jobs' state lives on the logging thread: stop them there, then end it
            handler.post {
                workers.values.forEach { it.stop() }
                workers.clear()
                jobs.clear()
                update()
            }
            thread.quitSafely()
        }
        if (wasRunning) sendBroadcast(BROADCAST_LOCATION_STOPPED)
    }

    override fun onBind(intent: Intent): IBinder = throw UnsupportedOperationException("Not implemented")

    private fun buildNotification(): Notification {
        val lowImportance = PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(getString(R.string.pref_key_notification_importance), false)
        val channelId = NOTIFICATION_ID.toString()
        notificationManager.createNotificationChannel(
            NotificationChannel(
                channelId, getString(R.string.app_name),
                if (lowImportance) NotificationManager.IMPORTANCE_MIN else NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val open = TaskStackBuilder.create(this)
            .addParentStack(LogjobsListViewActivity::class.java)
            .addNextIntent(Intent(this, LogjobsListViewActivity::class.java))
            .getPendingIntent(0, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notificationBuilder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notify_24dp)
            .setContentTitle(getString(R.string.app_name))
            .setPriority(if (lowImportance) NotificationCompat.PRIORITY_MIN else NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // the counts follow from the logging thread
            .setContentText(getString(R.string.is_running, "…", "…"))
            .setContentIntent(open)
        return notificationBuilder.build().also { notificationManager.notify(NOTIFICATION_ID, it) }
    }

    /** Shows the waiting and sent counts (logging thread: reads the database). */
    private fun updateNotificationContent() {
        val waiting = db.locationNotSyncedCount.toString()
        val sent = db.nbTotalSync.toString()
        notificationBuilder.setContentText(getString(R.string.is_running, waiting, sent))
        notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
    }

    private fun sendBroadcast(action: String) {
        sendBroadcast(Intent(action).setPackage(packageName))
    }

    private fun sendBroadcast(action: String, jobId: Long) {
        sendBroadcast(Intent(action).putExtra(BROADCAST_EXTRA_PARAM, jobId).setPackage(packageName))
    }

    /** The receivers run on the logging thread. */
    private fun registerReceivers() {
        fun register(receiver: BroadcastReceiver, action: String) {
            // system broadcasts: delivered even to a receiver that isn't exported
            ContextCompat.registerReceiver(this, receiver, IntentFilter(action), null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        register(batteryReceiver, Intent.ACTION_BATTERY_CHANGED)
        register(powerSaverReceiver, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        register(airplaneModeReceiver, Intent.ACTION_AIRPLANE_MODE_CHANGED)
        receiversRegistered = true
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = batteryLevel(intent)
            if (level != battery) {
                battery = level
                if (DEBUG) SystemLogger.i(TAG, "battery level changed $battery")
            }
        }
    }

    private val powerSaverReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            SystemLogger.d(TAG, "[POWER LISTENER] power saving state changed")
            if (running && BatterySaver.stopsLogging(context)) updateAllActiveLogjobs()
        }
    }

    private val airplaneModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            SystemLogger.d(TAG, "[AIRPLANE MODE LISTENER] airplane mode state changed")
            if (running && PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(getString(R.string.pref_key_offline_mode_awareness), false)
            ) {
                updateAllActiveLogjobs()
            }
        }
    }

    private fun batteryLevelOnce(): Double =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::batteryLevel) ?: 0.0

    /** Percent with two decimals, 0 when unknown. */
    private fun batteryLevel(intent: Intent): Double {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level == -1 || scale == -1) return 0.0
        return (level.toDouble() / scale * 100.0 * 100.0).roundToLong() / 100.0
    }

    private val gpsListener = JobsLocationListener()
    private val networkListener = JobsLocationListener()

    /** Hands each position to every job that's looking; one for GPS and one for the network provider. */
    private inner class JobsLocationListener : LocationListener {
        override fun onLocationChanged(location: Location) {
            // one that was on its way when the last job stopped looking
            val looking = workers.values.filter { it.lookingSince != null }
            if (looking.isEmpty()) return
            if (DEBUG) SystemLogger.d(TAG, "location changed [${location.provider}]: jobs ${looking.map { it.job.id }}, bat : $battery")
            val loc = CorrectingLocation(location)
            for (worker in looking) worker.handleLocationChange(loc)
            update()
        }

        override fun onProviderDisabled(provider: String) {
            if (DEBUG) SystemLogger.d(TAG, "location provider $provider disabled")
            when (provider) {
                LocationManager.GPS_PROVIDER -> sendBroadcast(BROADCAST_LOCATION_GPS_DISABLED)
                LocationManager.NETWORK_PROVIDER -> sendBroadcast(BROADCAST_LOCATION_NETWORK_DISABLED)
            }
        }

        override fun onProviderEnabled(provider: String) {
            if (DEBUG) SystemLogger.d(TAG, "location provider $provider enabled")
            when (provider) {
                LocationManager.GPS_PROVIDER -> sendBroadcast(BROADCAST_LOCATION_GPS_ENABLED)
                LocationManager.NETWORK_PROVIDER -> sendBroadcast(BROADCAST_LOCATION_NETWORK_ENABLED)
            }
        }

        // still called before Android 10, which has no default for it
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    /**
     * A position the phone can't have reached. Only for ones accurate enough for a job, as the
     * next is compared with it.
     */
    private fun isJump(loc: CorrectingLocation): Boolean {
        judged?.let { (last, jump) -> if (last === loc) return jump }
        val limits = JumpLimits.limits(this) ?: return false
        val fix = JumpFilter.Fix(
            loc.latitude, loc.longitude,
            accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0,
            seconds = loc.elapsedRealtimeNanos / 1e9,
            speed = if (loc.hasSpeed()) loc.speed.toDouble() else null,
        )
        val jump = jumpFilter.isJump(fix, limits)
        if (jump) SystemLogger.d(TAG, "position is an impossible jump from the last, left out")
        judged = loc to jump
        return jump
    }

    private fun acceptAndSyncLocation(jobId: Long, loc: CorrectingLocation) {
        if (inPrivatePlace(jobId, loc)) return
        db.addLocation(jobId, loc, battery)
        sendBroadcast(BROADCAST_LOCATION_UPDATED, jobId)
        updateNotificationContent()
        UploadWorker.request(applicationContext, jobId)
    }

    /**
     * A position the job leaves out: it may be in a private place. The worker carries on as if it
     * were kept, so the job waits its interval as usual. Jobs started by SMS log everywhere.
     */
    private fun inPrivatePlace(jobId: Long, loc: CorrectingLocation): Boolean {
        val job = jobs[jobId] ?: return false
        if (!job.skipPlaces || SmsStartedJobs.has(this, jobId)) return false
        val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null
        val place = PrivatePlace.covering(db.places, loc.latitude, loc.longitude, accuracy) ?: return false
        // the place's id only: the log is shared when asking for help
        SystemLogger.d(TAG, "job $jobId: position in private place #${place.id}, left out")
        return true
    }

    /** How one job gets its positions: on an interval, with GPS kept on, or on significant motion. */
    private abstract inner class LogjobWorker(val job: DBLogjob) : LookSchedule.Job {
        protected val jobId = job.id
        protected var lastLocation: CorrectingLocation? = null
        protected var lastUpdateRealtime = 0L
        private var timeout: Runnable? = null
        private var cachedNetworkResult: CorrectingLocation? = null
        /** What the interval counts from: the start of the last search, or when that was due. */
        private var intervalFrom = 0L
        override val intervalMillis = job.minTime * 1000L
        protected val useInterval = intervalMillis > 0
        override val looksAlways = false
        final override var due: Long? = null
            protected set
        final override var lookingSince: Long? = null
            private set

        protected fun isMinDistanceOk(loc: CorrectingLocation): Boolean {
            val last = lastLocation
            if (job.minDistance == 0 || last == null) return true
            val distance = SupportUtil.distance(last.latitude, loc.latitude, last.longitude, loc.longitude, last.altitude, loc.altitude)
            SystemLogger.d(TAG, "Distance with last point: $distance")
            SystemLogger.d(TAG, "Logjob minimum distance: ${job.minDistance}")
            return (distance >= job.minDistance).also { SystemLogger.d(TAG, "isMinDistanceOk? $it") }
        }

        protected fun isMinAccuracyOk(loc: CorrectingLocation): Boolean {
            SystemLogger.d(TAG, "Accuracy of current point: ${loc.accuracy}")
            return (loc.accuracy <= job.minAccuracy).also { SystemLogger.d(TAG, "isMinAccuracyOk? $it") }
        }

        fun startLooking(from: Long, withTimeout: Boolean) {
            stopLooking()
            lookingSince = SystemClock.elapsedRealtime()
            intervalFrom = from
            if (withTimeout && !looksAlways && job.locationRequestTimeout > 0) {
                SystemLogger.d(TAG, "Waiting ${job.locationRequestTimeout} seconds for timeout")
                timeout = Runnable(::onTimeout).also { handler.postDelayed(it, job.locationRequestTimeout * 1000L) }
            }
        }

        /** Stops the current search, and forgets when the next is due. */
        fun stopLooking() {
            timeout?.let(handler::removeCallbacks)
            timeout = null
            cachedNetworkResult = null
            lookingSince = null
            due = null
        }

        open fun stop() = stopLooking()

        abstract fun handleLocationChange(loc: CorrectingLocation)

        /** The search is over, and the next may begin at [next] (null without an interval). */
        protected abstract fun onSearchOver(next: Long?)

        /** Accepts the position and ends the search. */
        protected fun acceptAndStopLooking(loc: CorrectingLocation) {
            accept(loc)
            stopLooking()
            onSearchOver(if (useInterval) max(intervalFrom + intervalMillis, SystemClock.elapsedRealtime()) else null)
        }

        protected fun accept(loc: CorrectingLocation) {
            lastLocation = loc
            lastUpdateRealtime = loc.elapsedRealtimeNanos / 1_000_000
            acceptAndSyncLocation(jobId, loc)
        }

        /** No good position came in time: uses the network's, if there is one far enough from the last. */
        private fun onTimeout() {
            val cached = cachedNetworkResult
            if (cached != null && !isJump(cached) && isMinDistanceOk(cached)) {
                SystemLogger.d(TAG, "job $jobId: reached the time-out, using the network position")
                lastLocation = cached
                acceptAndSyncLocation(jobId, cached)
            } else {
                SystemLogger.d(TAG, "job $jobId: reached the time-out without a position")
            }
            stopLooking()
            val now = SystemClock.elapsedRealtime()
            val next = intervalFrom + intervalMillis
            // the phone slept through the time-out: rest for what it would have left of the interval
            val rest = (intervalMillis - job.locationRequestTimeout * 1000L).coerceAtLeast(0)
            onSearchOver(if (!useInterval) null else if (next >= now) next else now + rest)
            update()
        }

        /** Keeps a network position for the time-out, in case GPS finds nothing, if it's accurate enough. */
        private fun cacheNetworkResult(loc: CorrectingLocation) {
            if (isMinAccuracyOk(loc)) cachedNetworkResult = loc
        }

        /** A GPS position, or a network one when GPS isn't used, is judged; network ones wait. */
        private fun isFinal(loc: CorrectingLocation) = loc.provider == LocationManager.GPS_PROVIDER || !useGps

        /** Whether to judge the position now; a network one is kept for the time-out instead. */
        protected fun judgeNow(loc: CorrectingLocation): Boolean {
            if (isFinal(loc)) return true
            SystemLogger.d(TAG, "Network location returned first, caching")
            cacheNetworkResult(loc)
            return false
        }
    }

    /** Looks for a position after each interval and stops once it has a good one. */
    private inner class ClassicWorker(job: DBLogjob) : LogjobWorker(job) {
        override val setsBeat = true

        override fun onSearchOver(next: Long?) {
            due = next
        }

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!judgeNow(loc)) return
            if (isMinAccuracyOk(loc) && !isJump(loc) && isMinDistanceOk(loc)) {
                acceptAndStopLooking(loc)
            } else {
                SystemLogger.d(TAG, "job $jobId: not enough DISTANCE (min ${job.minDistance}) or ACCURACY (min ${job.minAccuracy}), or a JUMP, we skip this location")
            }
        }
    }

    /** Looks all the time and keeps a position once the interval has passed since the last. */
    private inner class ClassicGpsOnWorker(job: DBLogjob) : LogjobWorker(job) {
        override val setsBeat = false
        override val looksAlways = true

        override fun onSearchOver(next: Long?) = Unit

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!judgeNow(loc)) return
            val distanceOk = isMinDistanceOk(loc)
            val accuracyOk = isMinAccuracyOk(loc)
            val jump = accuracyOk && isJump(loc)
            val sinceLast = loc.elapsedRealtimeNanos / 1_000_000_000 - lastUpdateRealtime / 1000
            val timeOk = sinceLast >= job.minTime
            if (distanceOk && accuracyOk && !jump && timeOk) {
                accept(loc)
            } else {
                SystemLogger.d(TAG, "job $jobId: not enough DISTANCE ($distanceOk min ${job.minDistance}) or ACCURACY ($accuracyOk min ${job.minAccuracy}) or a JUMP ($jump) or TIME ($timeOk $sinceLast/${job.minTime}), we skip this location")
            }
        }
    }

    /** Looks for a position when the phone moves (and, in mixed mode, after each interval too). */
    private inner class SignificantMotionWorker(job: DBLogjob) : LogjobWorker(job) {
        private val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        private val useMixedMode = job.useSignificantMotionMixed
        /** When the interval is over, also after a time-out: motion before then waits for it. */
        private var intervalOver = 0L

        // once it has seen motion it's known when it looks next
        override val setsBeat get() = useMixedMode || due != null

        // the sensor calls back on the main thread: the work goes to the logging thread
        private val trigger = object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                handler.post { if (workers[jobId] === this@SignificantMotionWorker) onMotion() }
            }
        }

        private fun watchForMotion() {
            sensor?.let { sensorManager.requestTriggerSensor(trigger, it) }
        }

        override fun stop() {
            super.stop()
            sensor?.let { sensorManager.cancelTriggerSensor(trigger, it) }
        }

        override fun onSearchOver(next: Long?) {
            intervalOver = next ?: 0
            if (useMixedMode) due = next
            watchForMotion()
        }

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!judgeNow(loc)) return
            if (isMinAccuracyOk(loc) && !isJump(loc) && isMinDistanceOk(loc)) {
                acceptAndStopLooking(loc)
            } else {
                // the search goes on
                SystemLogger.d(TAG, "job $jobId: not enough DISTANCE (min ${job.minDistance}) or ACCURACY (min ${job.minAccuracy}), or a JUMP, we skip this location")
            }
        }

        private fun onMotion() {
            SystemLogger.d(TAG, "Significant motion seen, logjob $jobId")
            val now = SystemClock.elapsedRealtime()
            when {
                // already on it
                lookingSince != null -> Unit
                // in mixed mode the interval restarts from here
                !useInterval || useMixedMode || now >= intervalOver -> lookNow(this)
                else -> due = intervalOver
            }
            watchForMotion()
            update()
        }
    }

    companion object {
        private const val TAG = "LoggerService"
        private const val NOTIFICATION_ID = 1526756640

        /** Verbose logging (URLs with tokens, positions, server answers) only in debug builds. */
        @JvmField
        val DEBUG = BuildConfig.DEBUG

        /** The phone's battery level in percent, saved with each position. */
        @JvmField @Volatile
        var battery = -1.0

        @Volatile
        private var running = false

        /** The service is up and logging its jobs. */
        @JvmStatic
        fun isRunning() = running

        const val BROADCAST_LOCATION_STARTED = "net.eneiluj.nextcloud.phonetrack.broadcast.location_started"
        const val BROADCAST_LOCATION_STOPPED = "net.eneiluj.nextcloud.phonetrack.broadcast.location_stopped"
        const val BROADCAST_LOCATION_UPDATED = "net.eneiluj.nextcloud.phonetrack.broadcast.location_updated"
        const val BROADCAST_LOCATION_PERMISSION_DENIED = "net.eneiluj.nextcloud.phonetrack.broadcast.location_permission_denied"
        const val BROADCAST_LOCATION_NETWORK_DISABLED = "net.eneiluj.nextcloud.phonetrack.broadcast.network_disabled"
        const val BROADCAST_LOCATION_GPS_DISABLED = "net.eneiluj.nextcloud.phonetrack.broadcast.gps_disabled"
        const val BROADCAST_LOCATION_NETWORK_ENABLED = "net.eneiluj.nextcloud.phonetrack.broadcast.network_enabled"
        const val BROADCAST_LOCATION_GPS_ENABLED = "net.eneiluj.nextcloud.phonetrack.broadcast.gps_enabled"
        const val BROADCAST_LOCATION_DISABLED = "net.eneiluj.nextcloud.phonetrack.broadcast.location_disabled"
        const val BROADCAST_EXTRA_PARAM = "net.eneiluj.nextcloud.phonetrack.broadcast.extra_param"
        const val BROADCAST_ERROR_MESSAGE = "net.eneiluj.nextcloud.phonetrack.broadcast.error_message"
        const val UPDATE_NOTIFICATION = "net.eneiluj.nextcloud.phonetrack.UPDATE_NOTIFICATION"

        const val GET_NEXT_POINT = "getnextpoint"
    }
}
