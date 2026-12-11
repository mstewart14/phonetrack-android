package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import com.google.gson.GsonBuilder
import com.nextcloud.android.sso.api.NextcloudAPI
import com.nextcloud.android.sso.exceptions.NextcloudFilesAppAccountNotFoundException
import com.nextcloud.android.sso.exceptions.NoCurrentAccountSelectedException
import com.nextcloud.android.sso.helper.SingleAccountHelper
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity

/** Makes clients for the account set up in the settings. */
object AccountClient {
    private const val TAG = "AccountClient"

    /**
     * A client for the account as it's set up now; close it after use, since with a Nextcloud
     * Files account it holds a connection to that app.
     */
    @Throws(NextcloudFilesAppAccountNotFoundException::class, NoCurrentAccountSelectedException::class)
    fun create(context: Context): PhoneTrackClient {
        val app = context.applicationContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            val account = SingleAccountHelper.getCurrentSingleSignOnAccount(app)
            val api = NextcloudAPI(app, account, GsonBuilder().create(), connection)
            return PhoneTrackClient("", account.userId, "", api, app)
        }
        return PhoneTrackClient(
            prefs.getString(SettingsActivity.SETTINGS_URL, null) ?: SettingsActivity.DEFAULT_SETTINGS,
            prefs.getString(SettingsActivity.SETTINGS_USERNAME, null) ?: SettingsActivity.DEFAULT_SETTINGS,
            CredentialStore.getPassword(app),
            null,
            app,
        )
    }

    private val connection = object : NextcloudAPI.ApiConnectedListener {
        override fun onConnected() = Unit

        override fun onError(ex: Exception) {
            Log.d(TAG, "SSO connection failed: $ex")
        }
    }
}
