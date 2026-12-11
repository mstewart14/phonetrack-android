package net.eneiluj.nextcloud.phonetrack.util

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.LegacyTrustStore
import net.eneiluj.nextcloud.phonetrack.service.SentSms
import net.eneiluj.nextcloud.phonetrack.service.SmsAlarm

class PhoneTrack : Application() {

    override fun onCreate() {
        setAppTheme(getAppTheme(this))
        super.onCreate()
        // the activity log stays on (or off) across restarts
        SystemLogger.enabled = PreferenceManager.getDefaultSharedPreferences(this)
            .getBoolean(getString(R.string.pref_key_syslog_enabled), false)
        // move a password left in the default preferences out of backups,
        // even if it's never read again (e.g. when using the Nextcloud Files account)
        CredentialStore.migrate(this)
        SentSms.removeOld(this)
        // an SMS alarm cut off by the app being killed left the volume up
        SmsAlarm.restoreVolume(this)
        // certificates accepted with cert4android move to the new per-host pins (once)
        LegacyTrustStore.migrate(this)
        // HTTPS only: load the addresses allowed to use plain HTTP
        AllowedHttpAddresses.get(this)
        SystemLogger.attach(this)
    }

    companion object {
        private const val DARK_THEME = "darkTheme"

        fun setAppTheme(darkTheme: Boolean) = AppCompatDelegate.setDefaultNightMode(
            if (darkTheme) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO,
        )

        fun getAppTheme(context: Context): Boolean =
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(DARK_THEME, false)
    }
}
