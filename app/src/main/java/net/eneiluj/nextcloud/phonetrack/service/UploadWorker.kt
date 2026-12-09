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
import com.google.gson.GsonBuilder
import com.nextcloud.android.sso.api.NextcloudAPI
import com.nextcloud.android.sso.helper.SingleAccountHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.net.CertificateProblems
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.SessionServerSyncHelper
import net.eneiluj.nextcloud.phonetrack.persistence.WebTrackHelper
import net.eneiluj.nextcloud.phonetrack.util.CredentialStore
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClient
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.URISyntaxException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Sends the positions waiting in the database to their jobs' servers.
 *
 * WorkManager runs it once there is a network connection, so positions logged offline go as
 * soon as the phone is back online, even after a reboot. If a server fails while tracking is
 * on, another run is scheduled in five minutes. Runs never overlap: one waits for the other,
 * so no position is sent twice.
 */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val db = PhoneTrackSQLiteOpenHelper.getInstance(context)
    private val web by lazy { WebTrackHelper(context) }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val jobId = inputData.getLong(KEY_JOB_ID, 0)
        running.withLock {
            log("start, job ${if (jobId == 0L) "all" else jobId}")
            var anyError = false
            // positions logged while a pass was sending are picked up by the next pass
            for (pass in 1..MAX_PASSES) {
                val (sent, error) = uploadAll(jobId)
                anyError = error
                if (sent == 0 || error) break
            }
            // retry only if something failed and tracking is on
            if (anyError && LoggerService.isRunning()) {
                log("an upload failed, retrying in 5 minutes")
                enqueue(applicationContext, RETRY_WORK, request(0).setInitialDelay(5, TimeUnit.MINUTES).build())
            }
            if (LoggerService.isRunning()) {
                // the tracking notification shows how many positions are waiting
                applicationContext.startService(
                    Intent(applicationContext, LoggerService::class.java).putExtra(LoggerService.UPDATE_NOTIFICATION, true)
                )
            }
            broadcast(BROADCAST_SYNC_DONE) // stops the job list's loading animation
        }
        Result.success()
    }

    /** One pass over the jobs; returns how many positions were sent and whether any job failed. */
    private fun uploadAll(jobId: Long): Pair<Int, Boolean> {
        val logjobs = if (jobId == 0L) db.logjobs else listOfNotNull(db.getLogjob(jobId))
        if (logjobs.isNotEmpty()) {
            broadcast(BROADCAST_SYNC_STARTED) // starts the job list's loading animation
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        val groupSync = prefs.getString(applicationContext.getString(R.string.pref_key_group_sync), "0")?.toLongOrNull() ?: 0
        var sent = 0
        var anyError = false
        for (logjob in logjobs) {
            val locations = db.getLocationsToSyncOfLogjob(logjob.id)
            if (locations.isEmpty() || locations.size < groupSync) continue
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

    private fun upload(logjob: DBLogjob, locations: List<DBLogjobLocation>): Int = when {
        // Nextcloud Maps
        logjob.deviceName.isEmpty() && logjob.token.isEmpty() && logjob.url.isEmpty() -> {
            if (!SessionServerSyncHelper.isConfigured(applicationContext)) {
                throw IOException(applicationContext.getString(R.string.error_no_account_maps))
            }
            val client = phoneTrackClient()
            oneByOne(logjob, locations) { web.postPositionToMaps(client, toMap(it)) }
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

    /** A client for the account's server (Nextcloud Maps jobs). */
    private fun phoneTrackClient(): PhoneTrackClient {
        val context = applicationContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            val account = SingleAccountHelper.getCurrentSingleSignOnAccount(context)
            val api = NextcloudAPI(context, account, GsonBuilder().create(), object : NextcloudAPI.ApiConnectedListener {
                override fun onConnected() {}
                override fun onError(ex: Exception) {
                    log("SSO connection failed: $ex")
                }
            })
            PhoneTrackClient("", "", "", api, context)
        } else {
            PhoneTrackClient(
                prefs.getString(SettingsActivity.SETTINGS_URL, SettingsActivity.DEFAULT_SETTINGS) ?: "",
                prefs.getString(SettingsActivity.SETTINGS_USERNAME, SettingsActivity.DEFAULT_SETTINGS) ?: "",
                CredentialStore.getPassword(context) ?: "",
                null,
                context,
            )
        }
    }

    companion object {
        const val BROADCAST_SYNC_FAILED = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_failed"
        const val BROADCAST_SYNC_STARTED = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_started"
        const val BROADCAST_SYNC_DONE = "net.eneiluj.nextcloud.phonetrack.broadcast.sync_done"

        private const val TAG = "UploadWorker"
        private const val KEY_JOB_ID = "logjob_id"
        private const val UPLOAD_WORK = "upload"
        private const val RETRY_WORK = "upload-retry"
        private const val MAX_PASSES = 5

        /** Held while uploading, so runs never overlap. */
        private val running = Mutex()

        /** Sends every job's waiting positions once the phone is online. */
        @JvmStatic
        fun request(context: Context) = enqueue(context, UPLOAD_WORK, request(0).build())

        /** Sends one job's waiting positions once the phone is online. */
        @JvmStatic
        fun request(context: Context, jobId: Long) = enqueue(context, "$UPLOAD_WORK-$jobId", request(jobId).build())

        private fun request(jobId: Long) = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KEY_JOB_ID to jobId))

        /** A request already waiting covers this one; one that's running picks up new positions in its next pass. */
        private fun enqueue(context: Context, name: String, request: OneTimeWorkRequest) {
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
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
