package net.eneiluj.nextcloud.phonetrack.persistence

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.preference.PreferenceManager
import com.google.gson.GsonBuilder
import com.nextcloud.android.sso.api.NextcloudAPI
import com.nextcloud.android.sso.exceptions.NextcloudFilesAppAccountNotFoundException
import com.nextcloud.android.sso.exceptions.NoCurrentAccountSelectedException
import com.nextcloud.android.sso.exceptions.TokenMismatchException
import com.nextcloud.android.sso.helper.SingleAccountHelper
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.net.CertificateProblems
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.util.BackgroundTask
import net.eneiluj.nextcloud.phonetrack.util.CredentialStore
import net.eneiluj.nextcloud.phonetrack.util.ICallback
import net.eneiluj.nextcloud.phonetrack.util.IGetLastPosCallback
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClient
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil.LoginStatus
import org.json.JSONException
import java.io.IOException

/**
 * Talks to the account's server: keeps the local list of sessions in step with it, gets the
 * account's colour and avatar, and shares devices, creates sessions and gets positions for the
 * screens. It syncs again when the network comes back.
 *
 * Calls and callbacks are on the main thread; the requests run on a background thread.
 */
class SessionServerSyncHelper private constructor(private val dbHelper: PhoneTrackSQLiteOpenHelper) {

    private val appContext: Context = dbHelper.context
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var networkConnected = false

    // main thread only
    private var syncActive = false
    private var syncScheduled = false
    private var callbacksPush = mutableListOf<ICallback>()
    private var callbacksPull = mutableListOf<ICallback>()

    init {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        appContext.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (LoggerService.DEBUG) Log.d(TAG, "network available: sync sessions")
                    main.post(::syncIfPossible)
                }

                override fun onLost(network: Network) {
                    main.post { if (!isSyncPossible) broadcast(BROADCAST_NETWORK_UNAVAILABLE) }
                }
            },
        )
        updateNetworkStatus()
        // first sync once the app has started
        main.post(::syncIfPossible)
    }

    private fun syncIfPossible() {
        if (isSyncPossible) {
            scheduleSync(false)
            broadcast(BROADCAST_NETWORK_AVAILABLE)
        }
    }

    private fun broadcast(action: String) = appContext.sendBroadcast(Intent(action).setPackage(appContext.packageName))

    /** There's a network connection and an account is set up. */
    val isSyncPossible: Boolean
        get() {
            updateNetworkStatus()
            return networkConnected && isConfigured(appContext)
        }

    private fun updateNetworkStatus() {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
        networkConnected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        Log.d(TAG, if (networkConnected) "Network connection established." else "No network connection.")
    }

    /** Notifies if a request failed because of the server's certificate. */
    private fun reportCertificateProblem(e: IOException) {
        val url = PreferenceManager.getDefaultSharedPreferences(appContext).getString(SettingsActivity.SETTINGS_URL, null)
        CertificateProblems.report(appContext, e, url)
    }

    /** [callback] is told once the next sync, even one only pushing local changes, is done (once). */
    fun addCallbackPush(callback: ICallback) {
        callbacksPush.add(callback)
    }

    /** [callback] is told once the next full sync is done (once). */
    fun addCallbackPull(callback: ICallback) {
        callbacksPull.add(callback)
    }

    /**
     * Syncs now if possible and no sync is running; otherwise a full sync runs once the
     * current one is done.
     *
     * @param onlyLocalChanges only push local changes, rather than also getting the server's sessions
     */
    fun scheduleSync(onlyLocalChanges: Boolean) {
        Log.d(TAG, "Sync requested (${if (onlyLocalChanges) "onlyLocalChanges" else "full"}; sync ${if (syncActive) "" else "NOT "}active) ...")
        if (isSyncPossible && (!syncActive || onlyLocalChanges)) {
            Log.d(TAG, "... starting now")
            val callbacks = callbacksPush
            callbacksPush = mutableListOf()
            if (!onlyLocalChanges) {
                callbacks += callbacksPull
                callbacksPull = mutableListOf()
                syncScheduled = false
            }
            syncActive = true
            background({ pullSessions() }) { status -> syncDone(status, callbacks) }
            val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
            if (prefs.getBoolean(appContext.getString(R.string.pref_key_use_server_color), false)) {
                background({ request { saveServerColor(it.getColor()) } }) {}
            }
            background({ request { saveAvatar(it.getAvatar(null)) } }) { if (it.status == LoginStatus.OK) broadcast(BROADCAST_AVATAR_UPDATED) }
        } else {
            if (!onlyLocalChanges) {
                Log.d(TAG, "... scheduled")
                syncScheduled = true
            } else {
                Log.d(TAG, "... do nothing")
            }
            callbacksPush.forEach { it.onScheduled() }
        }
    }

    /** Updates or adds each of the server's sessions and removes those it no longer has. */
    private fun pullSessions(): Outcome<Unit> = request { client ->
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        val response = client.getSessions(
            prefs.getLong(SettingsActivity.SETTINGS_KEY_LAST_MODIFIED, 0),
            prefs.getString(SettingsActivity.SETTINGS_KEY_ETAG, null),
        )
        val local = dbHelper.tokenMap
        val url = accountUrl()
        val remote = response.sessions.map { it.toDBSession(url) }
        for (session in remote) {
            val known = local[session.token]
            when {
                known == null -> {
                    Log.v(TAG, "create session")
                    dbHelper.addSession(session)
                }
                known.name != session.name || known.nextURL != session.nextURL || known.publicToken == null ||
                    known.publicToken != session.publicToken || known.isFromShare != session.isFromShare ||
                    known.isPublic != session.isPublic -> {
                    Log.v(TAG, "session ${known.name} found locally -> needs update")
                    dbHelper.updateSession(known.id, session)
                }
                else -> Log.v(TAG, "session ${known.name} found locally -> does not need update")
            }
        }
        Log.d(TAG, "Remove remotely deleted Sessions")
        val remoteTokens = remote.mapTo(HashSet()) { it.token }
        for ((token, session) in local) {
            if (token !in remoteTokens) {
                Log.v(TAG, "   ... remove ${session.name}")
                dbHelper.deleteSession(session.id)
            }
        }
        // the ETag and Last-Modified make the next reply smaller (empty if nothing changed)
        prefs.edit {
            val etag = response.etag
            if (!etag.isNullOrEmpty()) putString(SettingsActivity.SETTINGS_KEY_ETAG, etag) else remove(SettingsActivity.SETTINGS_KEY_ETAG)
            if (response.lastModified != 0L) {
                putLong(SettingsActivity.SETTINGS_KEY_LAST_MODIFIED, response.lastModified)
            } else {
                remove(SettingsActivity.SETTINGS_KEY_LAST_MODIFIED)
            }
        }
    }

    private fun syncDone(outcome: Outcome<Unit>, callbacks: List<ICallback>) {
        if (outcome.status == LoginStatus.OK) {
            broadcast(BROADCAST_SESSIONS_SYNCED)
        } else {
            // the job list shows the error, if it's open
            val intent = Intent(BROADCAST_SESSIONS_SYNC_FAILED).setPackage(appContext.packageName)
            if (outcome.status != LoginStatus.JSON_FAILED) {
                intent.putExtra(LoggerService.BROADCAST_ERROR_MESSAGE, errorText(outcome))
            } else {
                Log.e(TAG, "Error while retrieving sessions: ${errorText(outcome)}")
            }
            appContext.sendBroadcast(intent)
            if (outcome.status == LoginStatus.SSO_TOKEN_MISMATCH) broadcast(BROADCAST_SSO_TOKEN_MISMATCH)
        }
        syncActive = false
        callbacks.forEach { it.onFinish() }
        // start the next sync if one was asked for meanwhile
        if (syncScheduled) scheduleSync(false)
    }

    /** Saves the server's theme colour as the app's colour (#abc or #aabbcc). */
    private fun saveServerColor(color: String?) {
        if (color == null || !color.startsWith("#")) return
        val full = if (color.length == 4) "#" + color.drop(1).map { "$it$it" }.joinToString("") else color
        Log.d(TAG, "COLOR from server is $full")
        val value = try {
            full.toColorInt()
        } catch (_: IllegalArgumentException) {
            return
        }
        PreferenceManager.getDefaultSharedPreferences(appContext).edit {
            putInt(appContext.getString(R.string.pref_key_color), value)
        }
    }

    private fun saveAvatar(avatar: String?) {
        if (avatar.isNullOrEmpty()) return
        if (LoggerService.DEBUG) Log.d(TAG, "avatar from server is $avatar")
        PreferenceManager.getDefaultSharedPreferences(appContext).edit {
            putString(appContext.getString(R.string.pref_key_avatar), avatar)
        }
    }

    /** The account's server address, which sessions are stored with. */
    private fun accountUrl(): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        val key = if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) SettingsActivity.SETTINGS_SSO_URL else SettingsActivity.SETTINGS_URL
        return prefs.getString(key, null) ?: SettingsActivity.DEFAULT_SETTINGS
    }

    /** A client for the account (made for each request, in case the settings changed); null if the SSO account is gone. */
    private fun createPhoneTrackClient(): PhoneTrackClient? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            return try {
                val account = SingleAccountHelper.getCurrentSingleSignOnAccount(appContext)
                val api = NextcloudAPI(appContext, account, GsonBuilder().create(), apiCallback)
                PhoneTrackClient("", account.userId, "", api, appContext)
            } catch (e: NextcloudFilesAppAccountNotFoundException) {
                Log.e(TAG, "NextcloudFilesAppAccountNotFoundException")
                null
            } catch (e: NoCurrentAccountSelectedException) {
                Log.e(TAG, "NoCurrentAccountSelectedException")
                null
            }
        }
        val url = prefs.getString(SettingsActivity.SETTINGS_URL, null) ?: SettingsActivity.DEFAULT_SETTINGS
        val username = prefs.getString(SettingsActivity.SETTINGS_USERNAME, null) ?: SettingsActivity.DEFAULT_SETTINGS
        return PhoneTrackClient(url, username, CredentialStore.getPassword(appContext), null, appContext)
    }

    private val apiCallback = object : NextcloudAPI.ApiConnectedListener {
        override fun onConnected() {
            Log.d(TAG, "API connected")
        }

        override fun onError(ex: Exception) = Unit
    }

    /** Whether [url] is the account's server (a trailing / doesn't matter). */
    fun isAccountUrl(url: String): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        val accountUrl = if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            try {
                SingleAccountHelper.getCurrentSingleSignOnAccount(appContext).url
            } catch (e: NextcloudFilesAppAccountNotFoundException) {
                Log.e(TAG, "NextcloudFilesAppAccountNotFoundException")
                return false
            } catch (e: NoCurrentAccountSelectedException) {
                Log.e(TAG, "NoCurrentAccountSelectedException")
                return false
            }
        } else {
            prefs.getString(SettingsActivity.SETTINGS_URL, null) ?: return false
        }
        return accountUrl.trimEnd('/') == url.trimEnd('/')
    }

    /**
     * Asks the server for the device's public share (made if needed); [callback] gets its
     * address, or null and the error. Returns false, without calling back, if there's no network.
     */
    fun shareDevice(token: String, deviceName: String, callback: (publicUrl: String?, error: String) -> Unit): Boolean {
        if (!isSyncPossible) return false
        background({
            request { client ->
                val shareToken = client.shareDevice(token, deviceName)
                if (LoggerService.DEBUG) Log.i(TAG, "share token $shareToken")
                shareToken?.let { accountUrl().trimEnd('/') + "/index.php/apps/phonetrack/publicSessionWatch/" + it }
            }
        }) { callback(it.value, errorText(it)) }
        return true
    }

    /**
     * Gets a session's positions: per device, the newest [limit] from [lastTimestamp] on, skipping
     * the [offset] newest of those; [callback] gets them. Returns false, without calling back, if
     * there's no network.
     */
    fun getSessionPositions(
        session: DBSession, lastTimestamp: Long?, limit: Long?, callback: IGetLastPosCallback, offset: Long = 0,
    ): Boolean {
        if (!isSyncPossible) return false
        background({ request { it.getSessionPositions(session, limit, lastTimestamp, offset) } }) {
            if (LoggerService.DEBUG) Log.i(TAG, "positions of ${it.value?.locations?.size ?: 0} devices")
            callback.onFinish(it.value?.locations.orEmpty(), it.value?.colors, errorText(it))
        }
        return true
    }

    /**
     * Sets [device]'s colour in [session] on the server; [callback] gets what became of it (null
     * if the request failed) and the error. Returns false, without calling back, if there's no network.
     */
    fun setDeviceColor(
        session: DBSession, device: String, color: String, callback: (PhoneTrackClient.ColorSaved?, String) -> Unit,
    ): Boolean {
        if (!isSyncPossible) return false
        background({ request { it.setDeviceColor(session.token, device, color) } }) { callback(it.value, errorText(it)) }
        return true
    }

    /**
     * Creates a session on the server; [callback] gets its token, or null and the error.
     * Returns false, without calling back, if there's no network.
     */
    fun createSession(sessionName: String, callback: (token: String?, error: String) -> Unit): Boolean {
        if (!isSyncPossible) return false
        val exists = Exception(appContext.getString(R.string.error_create_session_exists))
        background({ request(otherError = { LoginStatus.OK to exists }) { it.createSession(sessionName) } }) {
            callback(it.value, errorText(it))
        }
        return true
    }

    // ---- running requests

    /** What a request returned, or why it failed. */
    private class Outcome<T>(val status: LoginStatus, val value: T? = null, val error: Throwable? = null)

    /**
     * Runs [call] with a new client (on a background thread), turning its failures into a
     * status: [otherError] decides what any other exception means.
     */
    private fun <T> request(
        otherError: (Exception) -> Pair<LoginStatus, Throwable> = { LoginStatus.SERVER_FAILED to it },
        call: (PhoneTrackClient) -> T,
    ): Outcome<T> {
        val client = createPhoneTrackClient() ?: return Outcome(LoginStatus.SSO_TOKEN_MISMATCH)
        return try {
            Outcome(LoginStatus.OK, call(client))
        } catch (_: PhoneTrackClient.NotModifiedException) {
            Log.d(TAG, "No changes, nothing to do.")
            Outcome(LoginStatus.OK)
        } catch (e: IOException) {
            reportCertificateProblem(e)
            Log.e(TAG, "Exception", e)
            Outcome(LoginStatus.CONNECTION_FAILED, error = e)
        } catch (e: JSONException) {
            Log.e(TAG, "Exception", e)
            Outcome(LoginStatus.JSON_FAILED, error = e)
        } catch (e: TokenMismatchException) {
            Log.e(TAG, "Catch MISMATCHTOKEN", e)
            Outcome(LoginStatus.SSO_TOKEN_MISMATCH)
        } catch (e: Exception) {
            Log.e(TAG, "Exception", e)
            val (status, error) = otherError(e)
            Outcome(status, error = error)
        }
    }

    /** The error to show for a failed request ("" if it worked). */
    private fun errorText(outcome: Outcome<*>): String = buildString {
        if (outcome.status != LoginStatus.OK) {
            append(appContext.getString(R.string.error_sync, appContext.getString(outcome.status.str))).append("\n\n")
        }
        outcome.error?.let { append(it.javaClass.name).append(": ").append(it.message) }
    }

    /** Runs [work] on a background thread, one task at a time, then [done] on the main thread. */
    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        object : BackgroundTask<Unit, T>() {
            override fun doInBackground(vararg params: Unit): T = work()

            override fun onPostExecute(result: T) = done(result)
        }.execute()
    }

    companion object {
        private const val TAG = "SessionServerSyncHelper"

        const val BROADCAST_SESSIONS_SYNC_FAILED = "net.eneiluj.nextcloud.phonetrack.broadcast.sessions_sync_failed"
        const val BROADCAST_SESSIONS_SYNCED = "net.eneiluj.nextcloud.phonetrack.broadcast.sessions_synced"
        const val BROADCAST_SSO_TOKEN_MISMATCH = "net.eneiluj.nextcloud.phonetrack.broadcast.token_mismatch"
        const val BROADCAST_NETWORK_AVAILABLE = "net.eneiluj.nextcloud.phonetrack.broadcast.network_available"
        const val BROADCAST_NETWORK_UNAVAILABLE = "net.eneiluj.nextcloud.phonetrack.broadcast.network_unavailable"
        const val BROADCAST_AVATAR_UPDATED = "net.eneiluj.nextcloud.phonetrack.broadcast.avatar_updated"

        @Volatile
        private var instance: SessionServerSyncHelper? = null

        /** The one helper: it registers for network changes once. */
        @Synchronized
        fun getInstance(dbHelper: PhoneTrackSQLiteOpenHelper): SessionServerSyncHelper =
            instance ?: SessionServerSyncHelper(dbHelper).also { instance = it }

        /** A server address or the Nextcloud Files account is set (the login may still be wrong). */
        fun isNextcloudAccountConfigured(context: Context): Boolean {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            return !prefs.getString(SettingsActivity.SETTINGS_URL, null).isNullOrEmpty() ||
                prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)
        }

        /** An account is set up: the Nextcloud Files one, or a server address other than the default. */
        fun isConfigured(context: Context): Boolean {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            return prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false) ||
                SettingsActivity.DEFAULT_SETTINGS != prefs.getString(SettingsActivity.SETTINGS_URL, SettingsActivity.DEFAULT_SETTINGS)
        }
    }
}
