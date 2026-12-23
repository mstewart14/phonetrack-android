package net.eneiluj.nextcloud.phonetrack.android.activity

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.android.joblist.JobListHost
import net.eneiluj.nextcloud.phonetrack.android.joblist.JobListScreen
import net.eneiluj.nextcloud.phonetrack.android.joblist.JobListViewModel
import net.eneiluj.nextcloud.phonetrack.android.joblist.SmsInfoDialog
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.SessionServerSyncHelper
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.service.SentSms
import net.eneiluj.nextcloud.phonetrack.service.SmsListener
import net.eneiluj.nextcloud.phonetrack.service.UploadWorker
import net.eneiluj.nextcloud.phonetrack.util.ICallback
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger

/**
 * The main screen ([JobListScreen]). Asks for the permissions logging needs, starts the
 * logging service when jobs are on, syncs sessions when shown, and follows the service's
 * and the sync's broadcasts.
 */
class LogjobsListViewActivity : AppCompatActivity(), JobListHost {

    private val model: JobListViewModel by viewModels()
    private val db by lazy { PhoneTrackSQLiteOpenHelper.getInstance(this) }
    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(applicationContext) }
    private val snackbar = SnackbarHostState()

    private var refreshing by mutableStateOf(false)
    private var askBackgroundLocation by mutableStateOf(false)
    private var smsInfo by mutableStateOf<Pair<String, String>?>(null)

    private val accountSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.loadAccount()
        model.refresh()
        if (db.phonetrackServerSyncHelper.isSyncPossible) {
            synchronize()
        } else if (SessionServerSyncHelper.isConfigured(applicationContext)) {
            toast(getString(R.string.error_sync, getString(PhoneTrackClientUtil.LoginStatus.NO_NETWORK.str)), Toast.LENGTH_LONG)
        }
    }

    private val syncDone = object : ICallback {
        override fun onFinish() = runOnUiThread { model.refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        fixProviders()
        setContent {
            PhoneTrackTheme {
                JobListScreen(model, this, snackbar, refreshing)
                smsInfo?.let { (from, content) -> SmsInfoDialog(from, content) { smsInfo = null } }
                if (askBackgroundLocation) BackgroundLocationDialog()
            }
        }
        if (savedInstanceState == null) askPermissions()
        lifecycleScope.launch {
            val enabled = withContext(Dispatchers.IO) { db.enabledCount["1"] ?: 0 }
            if (enabled > 0) {
                SystemLogger.d(TAG, "Found enabled jobs => start loggerservice")
                startForegroundService(Intent(this@LogjobsListViewActivity, LoggerService::class.java))
            }
        }
        if (savedInstanceState == null) readSmsInfo(intent)
    }

    /** Only shows the SMS for the id PhoneTrack itself stored when it sent it. */
    private fun readSmsInfo(intent: Intent) {
        val id = intent.getStringExtra(PARAM_SMSINFO_ID) ?: return
        SentSms.take(this, id)?.let { smsInfo = it.from to it.content }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Intent.ACTION_SEARCH == intent.action) model.search(intent.getStringExtra(SearchManager.QUERY).orEmpty())
        readSmsInfo(intent)
    }

    @androidx.compose.runtime.Composable
    private fun BackgroundLocationDialog() {
        AlertDialog(
            onDismissRequest = { backgroundLocationAnswered(false) },
            title = { Text(stringResource(R.string.background_location_permission_title)) },
            text = {
                Text(
                    stringResource(R.string.background_location_permission_message) + "\n\n" +
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) packageManager.backgroundPermissionOptionLabel else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { backgroundLocationAnswered(true) }) { Text(stringResource(R.string.simple_yes)) }
            },
            dismissButton = { TextButton(onClick = { backgroundLocationAnswered(false) }) { Text(stringResource(R.string.simple_no)) } },
        )
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun locationPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }

    // The start-up questions come one at a time, each once the one before is answered (Android
    // drops a permission request made while another is showing): location, notifications,
    // background location, battery optimisation.

    private val locationAnswer = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { askNotifications() }
    private val notificationsAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBackground() }
    private val backgroundAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBattery() }

    /** Asked when logging finds it has no permission; nothing follows. */
    private val locationAgain = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    /** The start-up questions are being asked. */
    private var asking = false

    private fun askPermissions() {
        asking = true
        val location = locationPermissions()
        if (location.all(::granted)) askNotifications() else locationAnswer.launch(location)
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            notificationsAnswer.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askBackground()
        }
    }

    /** Android 11+: background location is granted in the app's settings, so explain first. */
    private fun askBackground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            askBackgroundLocation = true
        } else {
            askBattery()
        }
    }

    /** The answer to [BackgroundLocationDialog]. */
    private fun backgroundLocationAnswered(yes: Boolean) {
        askBackgroundLocation = false
        // this request takes the user to the app's settings page
        if (yes && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            backgroundAnswer.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            askBattery()
        }
    }

    /** Only once: after that it's in the settings. */
    @SuppressLint("BatteryLife") // logging in the background is what the app is for
    private fun askBattery() {
        asking = false
        if (prefs.getBoolean(PREF_BATTERY_ASKED, false) || SupportUtil.isIgnoringBatteryOptimizations(this)) return
        prefs.edit { putBoolean(PREF_BATTERY_ASKED, true) }
        SystemLogger.d(TAG, "request for ignoring battery optimizations")
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
        } catch (e: Exception) {
            SystemLogger.d(TAG, "Unable to request ignoring battery optimizations: $e")
        }
    }

    /** Old provider choices (before version 18) mapped to the current ones, once. */
    private fun fixProviders() {
        if (prefs.getBoolean("fixProvidersV18Done", false)) return
        val key = getString(R.string.pref_key_providers)
        val fixed = when (val current = prefs.getString(key, "1")) {
            "4", "5" -> "1"
            "6" -> "2"
            "7" -> "3"
            else -> current
        }
        prefs.edit {
            putString(key, fixed)
            putBoolean("fixProvidersV18Done", true)
        }
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
        model.loadAccount()
        refreshing = false
        if (db.phonetrackServerSyncHelper.isSyncPossible) synchronize()
        ContextCompat.registerReceiver(this, receiver, broadcasts, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(receiver)
    }

    private fun synchronize() {
        db.phonetrackServerSyncHelper.addCallbackPull(syncDone)
        db.phonetrackServerSyncHelper.scheduleSync(false)
    }

    // JobListHost

    override val hasAccount: Boolean get() = SessionServerSyncHelper.isConfigured(applicationContext)

    override val lastMapSession: Long get() = prefs.getLong(SettingsActivity.SETTINGS_LAST_SELECTED_SESSION_ID, -1)

    override fun openJob(id: Long, kind: JobKind) {
        startActivity(Intent(this, editorFor(kind)).putExtra(EditLogjobActivity.PARAM_LOGJOB_ID, id))
    }

    override fun newJob(kind: JobKind) {
        startActivity(Intent(this, editorFor(kind)))
    }

    private fun editorFor(kind: JobKind) = when (kind) {
        JobKind.PHONETRACK -> EditPhoneTrackLogjobActivity::class.java
        JobKind.CUSTOM -> EditCustomLogjobActivity::class.java
        JobKind.MAPS -> EditMapsLogjobActivity::class.java
    }

    override fun newSession(name: String) {
        val created = db.phonetrackServerSyncHelper.createSession(name) { sessionId, message ->
            if (sessionId != null) {
                lifecycleScope.launch { snackbar.showSnackbar(getString(R.string.action_session_created)) }
                synchronize()
            } else {
                toast(getString(R.string.error_create_session_helper, message), Toast.LENGTH_LONG)
            }
        }
        if (!created) toast(getString(R.string.error_create_session_network), Toast.LENGTH_LONG)
    }

    override fun openMap(sessionId: Long) {
        startActivity(Intent(this, MapActivity::class.java).putExtra(MapActivity.PARAM_SESSIONID, sessionId))
        prefs.edit { putLong(SettingsActivity.SETTINGS_LAST_SELECTED_SESSION_ID, sessionId) }
    }

    override fun openJobMap(jobId: Long) {
        startActivity(Intent(this, MapActivity::class.java).putExtra(MapActivity.PARAM_JOBID, jobId))
    }

    override fun openAccount() {
        accountSettings.launch(Intent(this, SettingsActivity::class.java))
    }

    override fun openSettings() {
        startActivity(Intent(this, PreferencesActivity::class.java))
    }

    override fun openAbout() {
        startActivity(Intent(this, AboutActivity::class.java))
    }

    override fun refresh() {
        refreshing = true
        if (db.phonetrackServerSyncHelper.isSyncPossible) {
            synchronize()
        } else if (SessionServerSyncHelper.isConfigured(applicationContext)) {
            // don't bother the user if there's no account
            toast(getString(R.string.error_sync, getString(PhoneTrackClientUtil.LoginStatus.NO_NETWORK.str)), Toast.LENGTH_LONG)
        }
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) { db.locationNotSyncedCount }
            if (pending > 0) {
                // the spinner stops when the upload is done
                UploadWorker.requestEverything(applicationContext)
                toast(getString(R.string.uploading_started))
            } else {
                refreshing = false
            }
        }
    }

    private fun toast(text: CharSequence, duration: Int = Toast.LENGTH_SHORT) =
        Toast.makeText(applicationContext, text, duration).show()

    private val broadcasts = IntentFilter().apply {
        listOf(
            // the list says what Battery Saver does to logging
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
            SmsListener.BROADCAST_LOGJOB_LIST_UPDATED,
            LoggerService.BROADCAST_LOCATION_STARTED,
            LoggerService.BROADCAST_LOCATION_STOPPED,
            LoggerService.BROADCAST_LOCATION_UPDATED,
            LoggerService.BROADCAST_LOCATION_DISABLED,
            LoggerService.BROADCAST_LOCATION_GPS_DISABLED,
            LoggerService.BROADCAST_LOCATION_NETWORK_DISABLED,
            LoggerService.BROADCAST_LOCATION_GPS_ENABLED,
            LoggerService.BROADCAST_LOCATION_NETWORK_ENABLED,
            LoggerService.BROADCAST_LOCATION_PERMISSION_DENIED,
            UploadWorker.BROADCAST_SYNC_DONE,
            UploadWorker.BROADCAST_SYNC_FAILED,
            SessionServerSyncHelper.BROADCAST_SESSIONS_SYNC_FAILED,
            SessionServerSyncHelper.BROADCAST_SESSIONS_SYNCED,
            SessionServerSyncHelper.BROADCAST_SSO_TOKEN_MISMATCH,
            SessionServerSyncHelper.BROADCAST_AVATAR_UPDATED,
        ).forEach(::addAction)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, SmsListener.BROADCAST_LOGJOB_LIST_UPDATED,
                LoggerService.BROADCAST_LOCATION_UPDATED -> model.refresh()
                UploadWorker.BROADCAST_SYNC_DONE -> {
                    // without a job: the whole upload is done
                    if (intent.getLongExtra(LoggerService.BROADCAST_EXTRA_PARAM, 0) == 0L) refreshing = false
                    model.refresh()
                }
                UploadWorker.BROADCAST_SYNC_FAILED -> {
                    toast(getString(R.string.uploading_failed) + "\n" + intent.getStringExtra(LoggerService.BROADCAST_ERROR_MESSAGE), Toast.LENGTH_LONG)
                    model.refresh()
                }
                SessionServerSyncHelper.BROADCAST_SESSIONS_SYNC_FAILED -> {
                    intent.getStringExtra(LoggerService.BROADCAST_ERROR_MESSAGE)?.let { toast(it, Toast.LENGTH_LONG) }
                    model.refresh()
                }
                SessionServerSyncHelper.BROADCAST_SESSIONS_SYNCED -> {
                    if (snackbar.currentSnackbarData?.visuals?.message == getString(R.string.error_token_mismatch)) {
                        snackbar.currentSnackbarData?.dismiss()
                    }
                    model.refresh()
                }
                SessionServerSyncHelper.BROADCAST_SSO_TOKEN_MISMATCH -> lifecycleScope.launch {
                    snackbar.showSnackbar(getString(R.string.error_token_mismatch), duration = SnackbarDuration.Indefinite)
                }
                SessionServerSyncHelper.BROADCAST_AVATAR_UPDATED -> model.loadAccount()
                LoggerService.BROADCAST_LOCATION_STARTED -> toast(getString(R.string.tracking_started))
                LoggerService.BROADCAST_LOCATION_STOPPED -> toast(getString(R.string.tracking_stopped))
                LoggerService.BROADCAST_LOCATION_GPS_DISABLED -> toast(getString(R.string.gps_disabled_warning), Toast.LENGTH_LONG)
                LoggerService.BROADCAST_LOCATION_NETWORK_DISABLED -> toast(getString(R.string.net_disabled_warning), Toast.LENGTH_LONG)
                LoggerService.BROADCAST_LOCATION_DISABLED -> toast(getString(R.string.location_disabled), Toast.LENGTH_LONG)
                LoggerService.BROADCAST_LOCATION_NETWORK_ENABLED -> toast(getString(R.string.using_network), Toast.LENGTH_LONG)
                LoggerService.BROADCAST_LOCATION_GPS_ENABLED -> toast(getString(R.string.using_gps), Toast.LENGTH_LONG)
                LoggerService.BROADCAST_LOCATION_PERMISSION_DENIED -> {
                    toast(getString(R.string.location_permission_denied), Toast.LENGTH_LONG)
                    if (!asking) locationAgain.launch(locationPermissions())
                }
            }
        }
    }

    companion object {
        private const val TAG = "LogjobsListViewActivity"

        private const val PREF_BATTERY_ASKED = "batteryOptimizationAsked"

        const val PARAM_SMSINFO_ID = "net.eneiluj.nextcloud.phonetrack.smsinfoId"

        const val CREDENTIALS_CHANGED = "net.eneiluj.nextcloud.phonetrack.CREDENTIALS_CHANGED"
        const val UPDATED_LOGJOBS = "net.eneiluj.nextcloud.phonetrack.UPDATED_LOGJOBS"
        const val UPDATED_LOGJOB_ID = "net.eneiluj.nextcloud.phonetrack.UPDATED_LOGJOB_ID"
    }
}
