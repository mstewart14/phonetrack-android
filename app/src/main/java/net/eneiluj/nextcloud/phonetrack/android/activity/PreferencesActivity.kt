package net.eneiluj.nextcloud.phonetrack.android.activity

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.NavUtils
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.settings.CertificatesScreen
import net.eneiluj.nextcloud.phonetrack.android.settings.PrivatePlacesScreen
import net.eneiluj.nextcloud.phonetrack.android.settings.SettingsHost
import net.eneiluj.nextcloud.phonetrack.android.settings.SettingsPrefs
import net.eneiluj.nextcloud.phonetrack.android.settings.SettingsScreen
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.service.UploadWorker
import net.eneiluj.nextcloud.phonetrack.util.MapUtils
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrack
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil

/** The app's settings, with Manage certificates as a page of its own. */
class PreferencesActivity : AppCompatActivity(), SettingsHost {

    private val smsPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        // without sending and receiving SMS there is nothing to listen with
        val needed = listOf(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
        if (needed.any { granted[it] == false }) {
            PreferenceManager.getDefaultSharedPreferences(this).edit { putBoolean(getString(R.string.pref_key_sms), false) }
        }
    }

    private val mapFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) MapUtils.importMapFile(this, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SettingsPrefs.storeDefaults(this)
        setContent {
            PhoneTrackTheme {
                var certificates by rememberSaveable { mutableStateOf(false) }
                var places by rememberSaveable { mutableStateOf(false) }
                if (certificates) {
                    BackHandler { certificates = false }
                    CertificatesScreen(onBack = { certificates = false })
                } else if (places) {
                    BackHandler { places = false }
                    PrivatePlacesScreen(onBack = { places = false })
                } else {
                    BackHandler { goUp() }
                    SettingsScreen(this, onBack = ::goUp, onOpenCertificates = { certificates = true }, onOpenPlaces = { places = true })
                }
            }
        }
    }

    /** Back to the job list, which is rebuilt so a new theme or colour shows there too. */
    private fun goUp() = NavUtils.navigateUpFromSameTask(this)

    override fun openAccount() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun openActivityLog() = startActivity(Intent(this, SyslogManagerActivity::class.java))

    override fun importMapFile() = mapFile.launch("*/*")

    override fun deleteMapFile() = MapUtils.showDeleteMapFileDialog(this)

    override fun requestSmsPermissions() {
        val all = arrayOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.GET_ACCOUNTS,
        )
        if (all.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            smsPermissions.launch(all)
        }
    }

    @SuppressLint("BatteryLife") // logging in the background is what the app is for
    override fun changeBatteryOptimization() {
        // asks to turn it off; the system's list is where it's turned on again
        val screen = if (SupportUtil.isIgnoringBatteryOptimizations(this)) {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri())
        }
        try {
            startActivity(screen)
        } catch (e: ActivityNotFoundException) {
            Log.w("PhoneTrack", "no battery optimization settings: $e")
        }
    }

    override fun providersChanged(value: String) {
        startService(Intent(this, LoggerService::class.java)
            .putExtra(UPDATED_PROVIDERS, true)
            .putExtra(UPDATED_PROVIDERS_VALUE, value))
    }

    override fun themeChanged(dark: Boolean) {
        PhoneTrack.setAppTheme(dark)
        recreate()
    }

    override fun colorChanged() = recreate()

    override fun uploadRulesChanged() = UploadWorker.request(applicationContext)

    override fun freezeRulesChanged() {
        lifecycleScope.launch {
            val enabled = withContext(Dispatchers.IO) {
                PhoneTrackSQLiteOpenHelper.getInstance(this@PreferencesActivity).logjobs.filter { it.isEnabled }
            }
            for (job in enabled) {
                startService(Intent(this@PreferencesActivity, LoggerService::class.java)
                    .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
                    .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, job.id))
            }
        }
    }

    companion object {
        const val UPDATED_PROVIDERS = "net.eneiluj.nextcloud.phonetrack.UPDATED_PROVIDERS"
        const val UPDATED_PROVIDERS_VALUE = "net.eneiluj.nextcloud.phonetrack.UPDATED_PROVIDERS_VALUE"
    }
}
