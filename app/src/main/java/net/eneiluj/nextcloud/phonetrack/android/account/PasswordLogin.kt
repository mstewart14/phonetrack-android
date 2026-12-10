package net.eneiluj.nextcloud.phonetrack.android.account

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.util.BackgroundTask
import net.eneiluj.nextcloud.phonetrack.util.CredentialStore
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClient

/** The account's login with a server address, user name and app password. */
object PasswordLogin {
    private const val TAG = "PasswordLogin"

    /**
     * Forgets the login, for when the Nextcloud Files account takes over: at once on the phone
     * and, if the server can be reached now, the app password there too.
     */
    fun forget(context: Context) {
        val app = context.applicationContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val url = prefs.getString(SettingsActivity.SETTINGS_URL, null).orEmpty()
        val username = prefs.getString(SettingsActivity.SETTINGS_USERNAME, null).orEmpty()
        val password = CredentialStore.getPassword(app)
        CredentialStore.clear(app)
        prefs.edit {
            remove(SettingsActivity.SETTINGS_USERNAME)
            remove(SettingsActivity.SETTINGS_KEY_ETAG)
            remove(SettingsActivity.SETTINGS_KEY_LAST_MODIFIED)
        }
        if (url.isEmpty() || username.isEmpty() || password.isEmpty()) return
        object : BackgroundTask<Unit, Unit>() {
            override fun doInBackground(vararg params: Unit) = try {
                PhoneTrackClient(url, username, password, null, app).deleteAppPassword()
                Log.i(TAG, "the server deleted the app password")
                Unit
            } catch (e: Exception) {
                // offline, refused, or already gone: the switch goes ahead anyway
                Log.w(TAG, "the app password stays on the server: $e")
                Unit
            }
        }.executeInParallel()
    }
}
