package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity

/**
 * Keeps the Nextcloud login password in its own preferences file, which is
 * excluded from Android backups and device transfers (see
 * res/xml/backup_rules.xml and res/xml/data_extraction_rules.xml).
 *
 * The password used to live in the default preferences file together with
 * ordinary settings; it is moved here when the app starts (see [PhoneTrack]).
 */
object CredentialStore {

    /** Must match the file name excluded in the backup rules. */
    internal const val PREFS_NAME = "credentials"

    fun getPassword(context: Context): String =
        prefs(context).getString(SettingsActivity.SETTINGS_PASSWORD, null) ?: SettingsActivity.DEFAULT_SETTINGS

    fun setPassword(context: Context, password: String) =
        prefs(context).edit { putString(SettingsActivity.SETTINGS_PASSWORD, password) }

    fun clear(context: Context) = prefs(context).edit { remove(SettingsActivity.SETTINGS_PASSWORD) }

    /** Moves a password still in the default preferences into the credentials file. */
    fun migrate(context: Context) {
        prefs(context)
    }

    @Synchronized
    private fun prefs(context: Context): SharedPreferences {
        val app = context.applicationContext
        val credentials = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaults = PreferenceManager.getDefaultSharedPreferences(app)
        if (defaults.contains(SettingsActivity.SETTINGS_PASSWORD)) {
            val old = defaults.getString(SettingsActivity.SETTINGS_PASSWORD, SettingsActivity.DEFAULT_SETTINGS)
            // commit, not apply: the old copy must not be removed before the new one is saved
            credentials.edit(commit = true) { putString(SettingsActivity.SETTINGS_PASSWORD, old) }
            defaults.edit(commit = true) { remove(SettingsActivity.SETTINGS_PASSWORD) }
        }
        return credentials
    }
}
