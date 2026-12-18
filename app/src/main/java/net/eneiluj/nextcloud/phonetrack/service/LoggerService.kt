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
import kotlin.math.roundToLong

/**
 * Logs the enabled jobs' positions to the database and asks for them to be uploaded.
 *
 * Everything that touches the jobs or the database runs on one thread, the logging thread:
 * location fixes, commands from [onStartCommand], the power saver, airplane mode and battery
 * receivers, significant-motion triggers and time-outs. The main thread only starts and stops
 * the service and posts work to [handler], so the job state needs no locking and the database
 * is never read on the main thread.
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
    private val gpsListeners = HashMap<Long, JobLocationListener>()
    private val networkListeners = HashMap<Long, JobLocationListener>()
    private val workers = HashMap<Long, LogjobWorker>()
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
        for (job in enabled) requestLocationUpdates(job.id, startTimeout = true, firstRequestAfterAccepted = true)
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
                for (jobId in jobs.keys.toList()) restartUpdates(jobId)
            }
            updateNotification -> updateNotificationContent()
            getNextPoint -> {
                val jobId = intent.getLongExtra(JOB_ID, 0)
                val worker = workers[jobId]
                if (jobId in jobs && worker != null) {
                    if (worker.shouldGetPositionAfterInterval()) {
                        SystemLogger.d(TAG, "[command] request location update for $jobId")
                        requestLocationUpdates(
                            jobId,
                            startTimeout = intent.getBooleanExtra(START_TIMEOUT, false),
                            firstRequestAfterAccepted = intent.getBooleanExtra(FIRST_REQ_AFTER_ACCEPTED, false),
                        )
                    } else {
                        // significant motion: no motion seen, only schedule the next look
                        SystemLogger.d(TAG, "[command] only schedule for $jobId")
                        worker.scheduleSampleAfterInterval(intent.getLongExtra(SCHEDULE_INTERVAL, 0))
                    }
                }
            }
            else -> if (DEBUG) SystemLogger.d(TAG, "onStartCommand: start without parameter")
        }
        firstRun = false
    }

    /** The user changed a job: restart its updates, or stop the service when none is left. */
    private fun handleLogjobUpdated(jobId: Long) {
        val wasThere = jobId in jobs
        updateLogjob(jobId)
        if (jobId in jobs) {
            if (running) {
                if (wasThere) restartUpdates(jobId) else requestLocationUpdates(jobId, startTimeout = true, firstRequestAfterAccepted = true)
            }
        } else if (jobs.isEmpty()) {
            stopSelf()
        }
    }

    private fun updateAllActiveLogjobs() {
        for (job in db.logjobs) if (job.isEnabled) handleLogjobUpdated(job.id)
    }

    /** Location permission granted, and not held back by power saving or airplane mode. */
    private fun canAccessLocation(): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val powerSave = (getSystemService(POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
        val airplane = SupportUtil.isAirplaneModeOn(this)
        if (DEBUG) {
            SystemLogger.d(TAG, "POWERSAVE mode: $powerSave")
            SystemLogger.d(TAG, "AIRPLANE mode: $airplane")
        }
        val respectPowerSave = prefs.getBoolean(getString(R.string.pref_key_power_saving_awareness), false)
        val respectAirplane = prefs.getBoolean(getString(R.string.pref_key_offline_mode_awareness), false)
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            // only exists from Android 10
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        val granted = needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
        return (!respectPowerSave || !powerSave) && (!respectAirplane || !airplane) && granted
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
        gpsListeners[job.id] = JobLocationListener(job.id)
        networkListeners[job.id] = JobLocationListener(job.id)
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
        if (job != null && job.isEnabled) {
            if (jobId in gpsListeners) {
                workers[jobId]?.stop()
                jobs[jobId] = job
                workers[jobId] = newWorker(job)
            } else {
                addJob(job)
            }
        } else if (jobId in gpsListeners) {
            stopJob(jobId)
            gpsListeners.remove(jobId)
            networkListeners.remove(jobId)
            jobs.remove(jobId)
            workers.remove(jobId)
        }
    }

    /** Restarts a job's location requests; false if no provider could be used. */
    private fun restartUpdates(jobId: Long): Boolean {
        if (DEBUG) SystemLogger.d(TAG, "location updates restart for job: $jobId")
        stopJob(jobId)
        return requestLocationUpdates(jobId, startTimeout = true, firstRequestAfterAccepted = true)
    }

    private fun stopJob(jobId: Long) {
        SystemLogger.d(TAG, "stop job $jobId => locManager.removeUpdates()")
        gpsListeners[jobId]?.let(locManager::removeUpdates)
        networkListeners[jobId]?.let(locManager::removeUpdates)
        // its pending time-out, next-point alarm and motion sensor (also for a deleted job)
        workers[jobId]?.stop()
    }

    /** Asks the enabled providers for positions for a job; true if at least one is on. */
    @Suppress("MissingPermission") // checked by canAccessLocation()
    private fun requestLocationUpdates(jobId: Long, startTimeout: Boolean, firstRequestAfterAccepted: Boolean): Boolean {
        SystemLogger.d(TAG, "requestLocationUpdates job $jobId")
        val job = jobs[jobId]
        val gps = gpsListeners[jobId]
        val network = networkListeners[jobId]
        val worker = workers[jobId]
        if (job == null || gps == null || network == null || worker == null) {
            SystemLogger.d(TAG, "requestLocationUpdates ERROR for job $jobId. Unexpected null value.")
            return false
        }
        if (!canAccessLocation()) {
            sendBroadcast(BROADCAST_LOCATION_PERMISSION_DENIED)
            if (DEBUG) SystemLogger.d(TAG, "Location permission denied")
            return false
        }
        // a new search, not an attempt to improve the accuracy of the current one
        if (firstRequestAfterAccepted) worker.updateLastAcquisitionStart()
        var any = false
        if (useNet) {
            locManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000, 0f, network, thread.looper)
            if (locManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                any = true
                if (DEBUG) SystemLogger.d(TAG, "requestLocationUpdates using network provider, min time ${job.minTime}")
            }
        }
        if (useGps) {
            locManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, gps, thread.looper)
            if (locManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                any = true
                if (DEBUG) SystemLogger.d(TAG, "requestLocationUpdates using gps provider, min time ${job.minTime}")
            }
        }
        if (!any) {
            sendBroadcast(BROADCAST_LOCATION_DISABLED)
            if (DEBUG) SystemLogger.d(TAG, "No available location updates")
        } else if (startTimeout) {
            if (DEBUG) SystemLogger.d(TAG, "requestLocationUpdates startResultTimeout()")
            worker.startResultTimeout()
        }
        return any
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
            handler.post { for (jobId in gpsListeners.keys.toList()) stopJob(jobId) }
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
            if (running && PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(getString(R.string.pref_key_power_saving_awareness), false)
            ) {
                updateAllActiveLogjobs()
            }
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

    /** Hands a job's positions to its worker; one for GPS and one for the network provider. */
    private inner class JobLocationListener(private val jobId: Long) : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (DEBUG) SystemLogger.d(TAG, "location changed [${location.provider}]: $jobId/${jobs[jobId]?.title}, bat : $battery")
            workers[jobId]?.handleLocationChange(CorrectingLocation(location))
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
    private abstract inner class LogjobWorker(protected val job: DBLogjob) {
        protected val jobId = job.id
        protected val gps: LocationListener? = gpsListeners[jobId]
        protected val network: LocationListener? = networkListeners[jobId]
        protected var lastLocation: CorrectingLocation? = null
        protected var lastUpdateRealtime = 0L
        protected var timeout: Runnable? = null
        protected var nextPointIntent: PendingIntent? = null
        protected var cachedNetworkResult: CorrectingLocation? = null
        protected val intervalMillis = job.minTime * 1000L
        protected val useInterval = intervalMillis > 0
        protected val locationTimeout = job.locationRequestTimeout
        protected var lastAcquisitionStart = System.currentTimeMillis() / 1000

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

        /** Remembers when this search for a position began. */
        fun updateLastAcquisitionStart() {
            lastAcquisitionStart = System.currentTimeMillis() / 1000
        }

        open fun stop() {
            cancelTimeout()
            nextPointIntent?.let(alarmManager::cancel)
        }

        protected fun cancelTimeout() {
            timeout?.let(handler::removeCallbacks)
            timeout = null
        }

        protected fun removeUpdates() {
            gps?.let(locManager::removeUpdates)
            network?.let(locManager::removeUpdates)
        }

        fun startResultTimeout() {
            cachedNetworkResult = null
            val onTimeout = timeoutAction() ?: return
            if (locationTimeout > 0) {
                cancelTimeout()
                timeout = Runnable(onTimeout).also { handler.postDelayed(it, locationTimeout * 1000L) }
                SystemLogger.d(TAG, "Waiting $locationTimeout seconds for timeout")
            }
        }

        /** By default a job gets a position once its interval is over. */
        open fun shouldGetPositionAfterInterval() = true

        /** What to do when no good position came in time; null for no time-out. */
        protected abstract fun timeoutAction(): (() -> Unit)?

        abstract fun handleLocationChange(loc: CorrectingLocation)

        abstract fun scheduleSampleAfterInterval(millisDelay: Long)

        /** Keeps a network position for the time-out, in case GPS finds nothing, if it's accurate enough. */
        protected fun cacheNetworkResult(loc: CorrectingLocation) {
            if (isMinAccuracyOk(loc)) cachedNetworkResult = loc
        }

        /** Accepts the cached network position if there is one far enough from the last, and stops searching. */
        protected fun useCachedNetworkResult(acceptedLog: String, noneLog: String) {
            val cached = cachedNetworkResult
            if (cached != null && isMinDistanceOk(cached)) {
                SystemLogger.d(TAG, acceptedLog)
                lastLocation = cached
                acceptAndSyncLocation(jobId, cached)
            } else {
                SystemLogger.d(TAG, noneLog)
            }
            removeUpdates()
            cachedNetworkResult = null
        }

        /** The time left of the interval after this search, in seconds (at least 0). */
        protected fun secondsToWait(): Long {
            val spent = System.currentTimeMillis() / 1000 - lastAcquisitionStart
            return (job.minTime - spent).coerceAtLeast(0).also {
                SystemLogger.d(TAG, "As we spent ${spent}s to search position, with interval=${job.minTime}, we now wait $it seconds before getting a new one")
            }
        }

        protected fun scheduleNextPoint(millisDelay: Long, withInterval: Boolean) {
            nextPointIntent?.let(alarmManager::cancel)
            val intent = Intent(this@LoggerService, LoggerService::class.java)
                .putExtra(GET_NEXT_POINT, true)
                .putExtra(JOB_ID, jobId)
                .putExtra(START_TIMEOUT, true)
                .putExtra(FIRST_REQ_AFTER_ACCEPTED, true)
            if (withInterval) intent.putExtra(SCHEDULE_INTERVAL, intervalMillis)
            val pending = PendingIntent.getService(this@LoggerService, jobId.toInt(), intent, PendingIntent.FLAG_IMMUTABLE)
            nextPointIntent = pending
            alarmManager.cancel(pending)
            val at = SystemClock.elapsedRealtime() + millisDelay
            if (SupportUtil.isDozing(this@LoggerService)) {
                // only invoked once per 15 minutes in doze mode
                SystemLogger.d(TAG, "Device is dozing, using infrequent alarm")
                // exact alarms need "Alarms & reminders" from Android 12 (off by default from 14);
                // without it the inexact one still fires while dozing, a little later
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
                }
            } else {
                alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending)
            }
        }

        /** A GPS position, or a network one when GPS isn't used, is judged; network ones wait. */
        protected fun isFinal(loc: CorrectingLocation) = loc.provider == LocationManager.GPS_PROVIDER || !useGps
    }

    /** Asks for a position after each interval and stops searching once it has a good one. */
    private inner class ClassicWorker(job: DBLogjob) : LogjobWorker(job) {
        override fun timeoutAction(): () -> Unit = {
            SystemLogger.d(TAG, "[LogjobClassicWorker] Location request timeout hit")
            useCachedNetworkResult(
                "Reached timeout for location request, using network cached location",
                "Reached timeout for location request, NO network location",
            )
            if (useInterval) {
                val wait = (intervalMillis - locationTimeout * 1000L).coerceAtLeast(0)
                SystemLogger.d(TAG, "Schedule next sample in ${wait / 1000} seconds [timeout reached]")
                scheduleSampleAfterInterval(wait)
            }
        }

        override fun scheduleSampleAfterInterval(millisDelay: Long) {
            SystemLogger.d(TAG, "Schedule location request in ${millisDelay / 1000.0} seconds")
            scheduleNextPoint(millisDelay, withInterval = false)
        }

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!isFinal(loc)) {
                SystemLogger.d(TAG, "Network location returned first, caching")
                cacheNetworkResult(loc)
                return
            }
            SystemLogger.d(TAG, "[LogjobClassicWorker] Got GPS result (or network one result without using GPS provider), immediately accepting")
            val ok = isMinDistanceOk(loc) and isMinAccuracyOk(loc)
            if (ok) {
                cachedNetworkResult = null
                lastLocation = loc
                acceptAndSyncLocation(jobId, loc)
                lastUpdateRealtime = loc.elapsedRealtimeNanos / 1_000_000
                cancelTimeout()
                if (useGps || useNet) {
                    removeUpdates()
                    SystemLogger.d(TAG, "[LogjobClassicWorker::handleLocationChange] remove updates because got position")
                }
                if (useInterval) {
                    SystemLogger.d(TAG, "Schedule next location request because we accepted a position")
                    scheduleSampleAfterInterval(secondsToWait() * 1000)
                }
            } else {
                SystemLogger.d(TAG, "[LogjobClassicWorker::handleLocationChange] Not enough DISTANCE (min ${job.minDistance}) or ACCURACY (min ${job.minAccuracy}), we skip this location")
            }
        }
    }

    /** Keeps the providers on and keeps a position once the interval has passed since the last. */
    private inner class ClassicGpsOnWorker(job: DBLogjob) : LogjobWorker(job) {
        override fun timeoutAction(): (() -> Unit)? = null

        override fun scheduleSampleAfterInterval(millisDelay: Long) = Unit

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!isFinal(loc)) {
                SystemLogger.d(TAG, "Network location returned first, caching")
                cacheNetworkResult(loc)
                return
            }
            SystemLogger.d(TAG, "[LogjobClassicGpsOnWorker::handleLocationChange] Got GPS result (or network one without using GPS provider), immediately accepting")
            val distanceOk = isMinDistanceOk(loc)
            val accuracyOk = isMinAccuracyOk(loc)
            val sinceLast = loc.elapsedRealtimeNanos / 1_000_000_000 - lastUpdateRealtime / 1000
            SystemLogger.d(TAG, "is $sinceLast >= ${job.minTime}?")
            val timeOk = sinceLast >= job.minTime
            SystemLogger.d(TAG, "isMinTimeOk? $timeOk")
            if (distanceOk && accuracyOk && timeOk) {
                cachedNetworkResult = null
                lastLocation = loc
                acceptAndSyncLocation(jobId, loc)
                lastUpdateRealtime = loc.elapsedRealtimeNanos / 1_000_000
            } else {
                SystemLogger.d(TAG, "Not enough DISTANCE ($distanceOk min ${job.minDistance}) or ACCURACY ($accuracyOk min ${job.minAccuracy}) or TIME ($timeOk $sinceLast/${job.minTime}), we skip this location")
            }
            // the location request keeps running: nothing to schedule
        }
    }

    /** Asks for a position when the phone moves (and, in mixed mode, after each interval too). */
    private inner class SignificantMotionWorker(job: DBLogjob) : LogjobWorker(job) {
        private val sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        private val useMixedMode = job.useSignificantMotionMixed
        private var motionDetected = false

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
            SystemLogger.e(TAG, "stop sigmotion sensor")
            sensor?.let { sensorManager.cancelTriggerSensor(trigger, it) }
        }

        override fun shouldGetPositionAfterInterval(): Boolean {
            // the interval is over: get a position if the phone moved, or always in mixed mode
            val should = motionDetected || useMixedMode
            SystemLogger.d(TAG, "[SigMotion] Interval is finished, should we get a location after having waited? => $should (motion detected: $motionDetected ; mixed mode: $useMixedMode)")
            return should
        }

        override fun timeoutAction(): () -> Unit = {
            SystemLogger.d(TAG, "[LogjobSignificantMotionWorker] Location request timeout hit")
            useCachedNetworkResult(
                "Reached timeout before GPS sample, using network sample",
                "Reached timeout before GPS sample, NO network sample",
            )
            motionDetected = false
            watchForMotion()
            if (useInterval) {
                val wait = (intervalMillis - locationTimeout * 1000L).coerceAtLeast(0)
                SystemLogger.d(TAG, "Schedule next location request in ${wait / 1000}s")
                scheduleSampleAfterInterval(wait)
            }
        }

        override fun scheduleSampleAfterInterval(millisDelay: Long) {
            SystemLogger.d(TAG, "Scheduling next location request in ${millisDelay / 1000.0}s")
            scheduleNextPoint(millisDelay, withInterval = true)
            watchForMotion()
        }

        override fun handleLocationChange(loc: CorrectingLocation) {
            if (!isFinal(loc)) {
                SystemLogger.d(TAG, "Network location returned first, caching")
                cacheNetworkResult(loc)
                return
            }
            SystemLogger.d(TAG, "[LogjobSignificantMotionWorker] Got location result, immediately accepting")
            val ok = isMinDistanceOk(loc) and isMinAccuracyOk(loc)
            if (ok) {
                cachedNetworkResult = null
                lastLocation = loc
                acceptAndSyncLocation(jobId, loc)
                lastUpdateRealtime = loc.elapsedRealtimeNanos / 1_000_000
                cancelTimeout()
                if (useGps || useNet) removeUpdates()
            } else {
                SystemLogger.d(TAG, "Not enough DISTANCE (min ${job.minDistance}) or ACCURACY (min ${job.minAccuracy}), we skip this location")
            }
            motionDetected = false
            watchForMotion()
            // a rejected position leaves the request running; this is called again with the next
            if (ok && useInterval) scheduleSampleAfterInterval(secondsToWait() * 1000)
        }

        private fun onMotion() {
            SystemLogger.d(TAG, "Significant motion seen, logjob $jobId")
            motionDetected = true
            val sinceLast = SystemClock.elapsedRealtime() - lastUpdateRealtime
            if (!useInterval || !useMixedMode) {
                // without an interval, or once it's over: sample now, unless a search is already on
                if (!useInterval || sinceLast > intervalMillis) {
                    var request = !useInterval
                    // an alarm waiting for the next interval means no search is running
                    nextPointIntent?.takeIf { useInterval }?.let {
                        alarmManager.cancel(it)
                        nextPointIntent = null
                        SystemLogger.d(TAG, "Triggering immediate location request after significant motion due to ${sinceLast / 1000.0} seconds since last point")
                        request = true
                    }
                    if (request) requestLocationUpdates(jobId, startTimeout = true, firstRequestAfterAccepted = true)
                }
            } else {
                // mixed mode: take a position now; the interval restarts from it
                SystemLogger.d(TAG, "Triggering immediate sample after significant motion because we're in MIXED mode")
                nextPointIntent?.let {
                    SystemLogger.d(TAG, "stop interval schedule runnable because MIXED mode")
                    alarmManager.cancel(it)
                    nextPointIntent = null
                }
                requestLocationUpdates(jobId, startTimeout = true, firstRequestAfterAccepted = true)
            }
            watchForMotion()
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
        const val FIRST_REQ_AFTER_ACCEPTED = "firstafteraccepted"
        const val START_TIMEOUT = "starttimeout"
        const val JOB_ID = "jobid"
        const val SCHEDULE_INTERVAL = "scheduleinterval"
    }
}
