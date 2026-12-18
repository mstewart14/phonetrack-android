package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.net.CertificateProblems
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.SessionServerSyncHelper
import net.eneiluj.nextcloud.phonetrack.persistence.WebTrackHelper
import net.eneiluj.nextcloud.phonetrack.util.AccountClient
import net.eneiluj.nextcloud.phonetrack.util.StoredPositions
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sends the positions waiting in the database to their jobs' servers.
 *
 * WorkManager runs it once there is a network connection, so positions logged offline go as
 * soon as the phone is back online, even after a reboot. If a server fails while tracking is
 * on, another run is scheduled in five minutes. Runs never overlap: one waits for the other,
 * so no position is sent twice.
 *
 * With "send by bunch" on, a job's positions wait until there are enough of them or the oldest
 * has waited as long as the settings allow; a run is scheduled for that moment.
 */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val db = PhoneTrackSQLiteOpenHelper.getInstance(context)
    private val web by lazy { WebTrackHelper(context) }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val jobId = inputData.getLong(KEY_JOB_ID, 0)
        val everything = inputData.getBoolean(KEY_EVERYTHING, false)
        running.withLock {
            log("start, job ${if (jobId == 0L) "all" else jobId}")
            var anyError = false
            val waits = mutableMapOf<Long, Long?>()
            // positions logged while a pass was sending are picked up by the next pass
            for (pass in 1..MAX_PASSES) {
                val (sent, error) = uploadAll(jobId, everything, waits)
                anyError = error
                if (sent == 0 || error) break
            }
            for ((id, wait) in waits) scheduleWaiting(id, wait)
            // retry only if something failed and tracking is on
            if (anyError && LoggerService.isRunning()) {
                log("an upload failed, retrying in 5 minutes")
                enqueue(
                    applicationContext, RETRY_WORK, request(0, everything, retry = true).setInitialDelay(5, TimeUnit.MINUTES).build(),
                    // this run still counts as the one scheduled, so keeping it would drop the next
                    if (inputData.getBoolean(KEY_RETRY, false)) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
                )
            }
            if (LoggerService.isRunning()) {
                // the tracking notification shows how many positions are waiting
                applicationContext.startService(
                    Intent(applicationContext, LoggerService::class.java).putExtra(LoggerService.UPDATE_NOTIFICATION, true)
                )
            }
            StoredPositions.trimIfDue(applicationContext, db)
            broadcast(BROADCAST_SYNC_DONE) // stops the job list's loading animation
        }
        Result.success()
    }

    /**
     * One pass over the jobs; returns how many positions were sent and whether any job failed.
     * [waits] gets, per job, how many seconds its positions still have to wait, null if none do.
     */
    private fun uploadAll(jobId: Long, everything: Boolean, waits: MutableMap<Long, Long?>): Pair<Int, Boolean> {
        val logjobs = if (jobId == 0L) db.logjobs else listOfNotNull(db.getLogjob(jobId))
        if (logjobs.isNotEmpty()) {
            broadcast(BROADCAST_SYNC_STARTED) // starts the job list's loading animation
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        val groupSync = prefs.getString(applicationContext.getString(R.string.pref_key_group_sync), "0")?.toLongOrNull() ?: 0
        val maxWait = prefs.getString(applicationContext.getString(R.string.pref_key_group_sync_max_wait), null)?.toLongOrNull()
            ?: DEFAULT_MAX_WAIT_MINUTES
        var sent = 0
        var anyError = false
        for (logjob in logjobs) {
            val locations = db.getLocationsToSyncOfLogjob(logjob.id)
            waits[logjob.id] = null
            if (locations.isEmpty()) continue
            if (!everything && locations.size < groupSync) {
                // without a maximum wait, only more positions get them sent
                if (maxWait == 0L) continue
                val wait = secondsToWait(locations.first().timestamp, maxWait, System.currentTimeMillis() / 1000)
                if (wait > 0) {
                    waits[logjob.id] = wait
                    continue
                }
            }
            try {
                sent += upload(logjob, locations)
                db.resetLastSyncError(logjob.id)
            } catch (e: Exception) {
                if (e is IOException) {
                    // an untrusted certificate: tell the user (sending stays paused for this job)
                    CertificateProblems.report(applicationContext, e, logjob.url)
                }
                anyError = true
                failed(e, logjob.id)
            }
        }
        return sent to anyError
    }

    /** Schedules the run that sends a job's waiting positions in [wait] seconds; null if none wait. */
    private fun scheduleWaiting(jobId: Long, wait: Long?) {
        val name = "$WAITING_WORK-$jobId"
        // replacing or cancelling the work this run belongs to would stop this run
        val own = inputData.getBoolean(KEY_WAITING, false) && inputData.getLong(KEY_JOB_ID, 0) == jobId
        if (wait != null) {
            log("job $jobId waits $wait seconds for more positions")
            enqueue(
                applicationContext, name, request(jobId, waiting = true).setInitialDelay(wait, TimeUnit.SECONDS).build(),
                if (own) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE,
            )
        } else if (!own) {
            WorkManager.getInstance(applicationContext).cancelUniqueWork(name)
        }
    }

    private fun upload(logjob: DBLogjob, locations: List<DBLogjobLocation>): Int = when {
        // Nextcloud Maps
        logjob.deviceName.isEmpty() && logjob.token.isEmpty() && logjob.url.isEmpty() -> {
            if (!SessionServerSyncHelper.isConfigured(applicationContext)) {
                throw IOException(applicationContext.getString(R.string.error_no_account_maps))
            }
            AccountClient.create(applicationContext).use { client ->
                oneByOne(logjob, locations) { web.postPositionToMaps(client, toMap(it)) }
            }
        }
        // PhoneTrack: a few one by one, more in batches of 200
        logjob.deviceName.isNotEmpty() && logjob.token.isNotEmpty() -> {
            if (locations.size <= 5) {
                val url = web.getUrlFromPhoneTrackLogjob(logjob)
                oneByOne(logjob, locations) { web.postPositionToPhoneTrack(url, toMap(it)) }
            } else {
                val url = web.getUrlMultipleFromPhoneTrackLogjob(logjob)
                for (batch in locations.chunked(200)) {
                    web.postMultiplePositionsToPhoneTrack(url, toJson(batch))
                    for (loc in batch) {
                        db.setLocationSynced(loc.id)
                        db.incNbSync(logjob)
                    }
                    db.setLastSyncTimestamp(logjob.id, System.currentTimeMillis() / 1000)
                    broadcast(BROADCAST_SYNC_DONE, logjob.id) // updates the job's sent count
                }
                locations.size
            }
        }
        // custom address
        else -> oneByOne(logjob, locations) {
            if (logjob.post) {
                web.sendPOSTPositionToCustom(logjob.url, toMap(it), logjob.login, logjob.password, logjob.json)
            } else {
                web.sendGETPositionToCustom(logjob.url, toMap(it), logjob.login, logjob.password)
            }
        }
    }

    private inline fun oneByOne(logjob: DBLogjob, locations: List<DBLogjobLocation>, send: (DBLogjobLocation) -> Unit): Int {
        for (loc in locations) {
            send(loc)
            db.setLocationSynced(loc.id)
            db.incNbSync(logjob)
            db.setLastSyncTimestamp(logjob.id, System.currentTimeMillis() / 1000)
            broadcast(BROADCAST_SYNC_DONE, logjob.id) // updates the job's sent count
        }
        return locations.size
    }

    /** Records the error on the job and tells the job list. */
    private fun failed(e: Exception, jobId: Long) {
        val context = applicationContext
        val message = when (e) {
            is UnknownHostException -> context.getString(R.string.e_unknown_host, e.message)
            is MalformedURLException, is URISyntaxException -> context.getString(R.string.e_bad_url, e.message)
            is ConnectException, is NoRouteToHostException -> context.getString(R.string.e_connect, e.message)
            else -> e.message ?: e.toString()
        }
        log("job $jobId failed: $message")
        db.setLastSyncError(jobId, System.currentTimeMillis() / 1000, message)
        context.sendBroadcast(
            Intent(BROADCAST_SYNC_FAILED).setPackage(context.packageName)
                .putExtra(LoggerService.BROADCAST_EXTRA_PARAM, jobId)
                .putExtra(LoggerService.BROADCAST_ERROR_MESSAGE, message)
        )
    }

    private fun broadcast(action: String, jobId: Long? = null) {
        val intent = Intent(action).setPackage(applicationContext.packageName)
        if (jobId != null) intent.putExtra(LoggerService.BROADCAST_EXTRA_PARAM, jobId)
        applicationContext.sendBroadcast(intent)
    }

    companion object {
        const val BROADCAST_SYNC_FAILED = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_failed"
        const val BROADCAST_SYNC_STARTED = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_started"
        const val BROADCAST_SYNC_DONE = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_done"

        private const val TAG = "UploadWorker"
        private const val KEY_JOB_ID = "logjob_id"
        private const val KEY_EVERYTHING = "everything"
        private const val KEY_WAITING = "waiting"
        private const val KEY_RETRY = "retry"
        private const val UPLOAD_WORK = "upload"
        private const val EVERYTHING_WORK = "upload-everything"
        private const val WAITING_WORK = "upload-waiting"
        private const val RETRY_WORK = "upload-retry"
        private const val MAX_PASSES = 5

        /** How long positions wait for a bunch to fill up, unless set otherwise; 0 is no limit. */
        const val DEFAULT_MAX_WAIT_MINUTES = 15L

        /** Held while uploading, so runs never overlap. */
        private val running = Mutex()

        /** Sends every job's waiting positions once the phone is online. */
        @JvmStatic
        fun request(context: Context) = enqueue(context, UPLOAD_WORK, request(0).build())

        /** The same, without waiting for bunches to fill up: the user asked for it. */
        fun requestEverything(context: Context) = enqueue(context, EVERYTHING_WORK, request(0, everything = true).build())

        /** Sends one job's waiting positions once the phone is online. */
        @JvmStatic
        fun request(context: Context, jobId: Long) = enqueue(context, "$UPLOAD_WORK-$jobId", request(jobId).build())

        private fun request(
            jobId: Long, everything: Boolean = false, waiting: Boolean = false, retry: Boolean = false,
        ) = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KEY_JOB_ID to jobId, KEY_EVERYTHING to everything, KEY_WAITING to waiting, KEY_RETRY to retry))

        /** A request already waiting covers this one; one that's running picks up new positions in its next pass. */
        private fun enqueue(
            context: Context, name: String, request: OneTimeWorkRequest, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
        ) {
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
        }

        /**
         * How many seconds positions still wait, the oldest being from [oldest]; 0 once it has
         * waited [maxWaitMinutes]. Never longer than that, even if the phone's clock was put back.
         */
        fun secondsToWait(oldest: Long, maxWaitMinutes: Long, now: Long): Long {
            val maxWait = maxWaitMinutes * 60
            return (maxWait - (now - oldest)).coerceIn(0, maxWait)
        }

        private fun log(message: String) {
            if (LoggerService.DEBUG) SystemLogger.d(TAG, message)
        }

        @JvmStatic
        fun toMap(loc: DBLogjobLocation): Map<String, String> = mapOf(
            WebTrackHelper.PARAM_TIME to loc.timestamp.toString(),
            WebTrackHelper.PARAM_LAT to loc.lat.toString(),
            WebTrackHelper.PARAM_LON to loc.lon.toString(),
            WebTrackHelper.PARAM_ALT to (loc.altitude?.toString() ?: ""),
            WebTrackHelper.PARAM_ACCURACY to (loc.accuracy?.toString() ?: ""),
            WebTrackHelper.PARAM_SPEED to (loc.speed?.toString() ?: ""),
            WebTrackHelper.PARAM_BEARING to (loc.bearing?.toString() ?: ""),
            WebTrackHelper.PARAM_SATELLITES to (loc.satellites?.toString() ?: ""),
            WebTrackHelper.PARAM_BATTERY to loc.battery.toString(),
            WebTrackHelper.PARAM_USERAGENT to (loc.userAgent ?: ""),
        )

        /** The PhoneTrack batch format: {"points": [[lat, lon, time, alt, acc, bat, sat, ua, speed, bearing], ...]} */
        @JvmStatic
        fun toJson(locations: List<DBLogjobLocation>): JSONObject {
            val points = JSONArray()
            for (loc in locations) {
                points.put(
                    // "as Any?" keeps a missing value as JSON null (put(double) would throw on it)
                    JSONArray().put(loc.lat).put(loc.lon).put(loc.timestamp).put(loc.altitude as Any?).put(loc.accuracy as Any?)
                        .put(loc.battery as Any?).put(loc.satellites as Any?).put(loc.userAgent as Any?)
                        .put(loc.speed as Any?).put(loc.bearing as Any?)
                )
            }
            return JSONObject().put("points", points)
        }
    }
}
