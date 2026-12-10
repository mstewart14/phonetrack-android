package net.eneiluj.nextcloud.phonetrack.android.activity

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.nextcloud.android.sso.AccountImporter
import com.nextcloud.android.sso.exceptions.AccountImportCancelledException
import com.nextcloud.android.sso.exceptions.SSOException
import com.nextcloud.android.sso.helper.SingleAccountHelper
import com.nextcloud.android.sso.model.SingleSignOnAccount
import com.nextcloud.android.sso.ui.UiExceptionManager
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.account.AccountHost
import net.eneiluj.nextcloud.phonetrack.android.account.AccountScreen
import net.eneiluj.nextcloud.phonetrack.android.account.ConnectingScreen
import net.eneiluj.nextcloud.phonetrack.android.account.LoginGrants
import net.eneiluj.nextcloud.phonetrack.android.account.PasswordLogin
import net.eneiluj.nextcloud.phonetrack.android.account.WebLoginScreen
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.CertificateDialog
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.util.CredentialStore
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil.LoginStatus
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Settings → Account: the Nextcloud Files app's account, or a server logged into with its
 * login page. The server address, user name and app password are stored for syncing.
 * HTTP allowed and certificates trusted during a login that isn't completed are taken back.
 */
class SettingsActivity : AppCompatActivity(), AccountHost {

    private enum class Page { FORM, WEB, CONNECTING }

    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(applicationContext) }

    private var page by mutableStateOf(Page.FORM)
    private var webUrl by mutableStateOf("")
    private var useFilesAccount by mutableStateOf(false)

    /** A login for another server than the one typed, waiting for the user's yes or no. */
    private var otherServer by mutableStateOf<OtherServer?>(null)

    private class OtherServer(val url: String, val username: String, val password: String)

    private val grants by lazy { LoginGrants(TrustedCertificates.get(this), AllowedHttpAddresses.get(this)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        useFilesAccount = prefs.getBoolean(SETTINGS_USE_SSO, false)
        val savedUrl = prefs.getString(SETTINGS_URL, DEFAULT_SETTINGS) ?: DEFAULT_SETTINGS
        setContent {
            PhoneTrackTheme {
                when (page) {
                    Page.FORM -> AccountScreen(this, useFilesAccount, savedUrl, onBack = ::finish)
                    Page.WEB -> {
                        BackHandler { backToForm() }
                        WebLoginScreen(
                            this,
                            webUrl,
                            onBack = ::backToForm,
                            beforeTrustQuestion = grants::aboutToTrust,
                            onLoginData = ::loginFromWebPage,
                        )
                    }
                    Page.CONNECTING -> {
                        BackHandler {}
                        ConnectingScreen(onBack = {})
                    }
                }
                otherServer?.let { OtherServerDialog(it) }
            }
        }
    }

    /** Asks before logging in to a server other than the one typed. */
    @Composable
    private fun OtherServerDialog(login: OtherServer) {
        fun answer(use: Boolean) {
            otherServer = null
            if (use) checkLogin(login.url, login.username, login.password) else backToForm()
        }
        AlertDialog(
            onDismissRequest = { answer(false) },
            title = { Text(stringResource(R.string.login_other_server_title)) },
            text = { Text(stringResource(R.string.login_other_server_message, login.url, webUrl)) },
            confirmButton = { TextButton(onClick = { answer(true) }) { Text(stringResource(R.string.simple_yes)) } },
            dismissButton = { TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.simple_no)) } },
        )
    }

    override fun onDestroy() {
        // left mid-login (or turned: the login starts over from the form)
        grants.revoke()
        super.onDestroy()
    }

    /** The login was abandoned or failed. */
    private fun backToForm() {
        grants.revoke()
        page = Page.FORM
    }

    override fun connect(url: String) {
        if (AllowedHttpAddresses.isHttp(url)) grants.allowHttp(url)
        webUrl = url
        page = Page.WEB
    }

    override fun pickFilesAccount() {
        try {
            AccountImporter.pickNewAccount(this)
        } catch (e: SSOException) {
            // the Files app isn't installed, or the accounts permission was refused
            Log.w("PhoneTrack", "Cannot choose a Files app account: $e")
            UiExceptionManager.showDialogForException(this, e)
        }
    }

    @Deprecated("The account picker answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        try {
            AccountImporter.onActivityResult(requestCode, resultCode, data, this, ::useAccount)
        } catch (e: AccountImportCancelledException) {
            Log.v("PhoneTrack", "Account import was cancelled")
        }
    }

    private fun useAccount(account: SingleSignOnAccount) {
        SingleAccountHelper.applyCurrentAccount(this, account.name)
        PasswordLogin.forget(this)
        prefs.edit {
            putBoolean(SETTINGS_USE_SSO, true)
            putString(SETTINGS_SSO_URL, account.url + "/")
            putString(SETTINGS_SSO_USERNAME, account.name)
        }
        useFilesAccount = true
        credentialsChanged()
    }

    override fun stopUsingFilesAccount() {
        prefs.edit {
            putBoolean(SETTINGS_USE_SSO, false)
            putString(SETTINGS_URL, DEFAULT_SETTINGS)
        }
        useFilesAccount = false
        // the sessions belonged to that account
        lifecycleScope.launch(Dispatchers.IO) { PhoneTrackSQLiteOpenHelper.getInstance(applicationContext).clearSessions() }
    }

    private fun loginFromWebPage(link: String) {
        val info = try {
            parseLoginDataUrl(LOGIN_DATA_PREFIX, link)
        } catch (e: IllegalArgumentException) {
            Log.e("PhoneTrack", "Invalid login data from server: ${e.message}")
            Toast.makeText(this, getString(R.string.error_invalid_login, e.message), Toast.LENGTH_LONG).show()
            backToForm()
            return
        }
        val server = info.serverAddress
        val user = info.username
        val password = info.password
        if (server != null && user != null && password != null) {
            val url = normalizeUrlSuffix(server)
            // any page reached from the login page could hand over a login: only the server typed is used unasked
            if (sameHost(url, webUrl)) checkLogin(url, user, password) else otherServer = OtherServer(url, user, password)
        }
    }

    /** Checks the login with the server; if it works, stores it and returns to the settings. */
    private fun checkLogin(url: String, username: String, password: String) {
        page = Page.CONNECTING
        lifecycleScope.launch {
            var untrusted: UntrustedCertificateException? = null
            val status = withContext(Dispatchers.IO) {
                try {
                    PhoneTrackClientUtil.isValidLogin(applicationContext, url, username, password)
                } catch (e: UntrustedCertificateException) {
                    untrusted = e
                    LoginStatus.CERTIFICATE_UNTRUSTED
                }
            }
            val problem = untrusted
            when {
                status == LoginStatus.OK -> {
                    prefs.edit {
                        putString(SETTINGS_URL, url)
                        putString(SETTINGS_USERNAME, username)
                        remove(SETTINGS_KEY_ETAG)
                        remove(SETTINGS_KEY_LAST_MODIFIED)
                    }
                    CredentialStore.setPassword(this@SettingsActivity, password)
                    grants.keep(url)
                    credentialsChanged()
                }
                problem != null -> {
                    grants.aboutToTrust(problem.host)
                    CertificateDialog.show(this@SettingsActivity, problem) { trusted ->
                        // trusted: try again with the certificate pinned
                        if (trusted) checkLogin(url, username, password) else backToForm()
                    }
                }
                else -> {
                    Log.e("PhoneTrack", "invalid login")
                    Toast.makeText(applicationContext, getString(R.string.error_invalid_login, getString(status.str)), Toast.LENGTH_LONG).show()
                    backToForm()
                }
            }
        }
    }

    private fun credentialsChanged() {
        setResult(RESULT_OK, Intent().putExtra(LogjobsListViewActivity.CREDENTIALS_CHANGED, CREDENTIALS_CHANGED))
        finish()
    }

    /** The fields of an `nc://login/` link; any may be missing. */
    class LoginUrlInfo {
        @JvmField var serverAddress: String? = null
        @JvmField var username: String? = null
        @JvmField var password: String? = null
    }

    companion object {
        const val SETTINGS_USE_SSO = "settingsUseSSO"
        const val SETTINGS_SSO_URL = "settingsSSOUrl"
        const val SETTINGS_SSO_USERNAME = "settingsSSOUsername"
        const val SETTINGS_URL = "settingsUrl"
        const val SETTINGS_USERNAME = "settingsUsername"
        const val SETTINGS_PASSWORD = "settingsPassword"
        const val SETTINGS_KEY_ETAG = "sessions_last_etag"
        const val SETTINGS_KEY_LAST_MODIFIED = "sessions_last_modified"
        const val SETTINGS_LAST_SELECTED_SESSION_ID = "settingsLastSelectedSessionId"
        const val DEFAULT_SETTINGS = ""
        const val CREDENTIALS_CHANGED = 3

        private const val LOGIN_DATA_PREFIX = "nc://login/"
        private const val KEY_VALUE_SEPARATOR = ":"
        private const val WEBDAV_PATH = "/remote.php/webdav"

        /**
         * The fields of a login link such as `nc://login/server:…&user:…&password:…`, each
         * optional and URL-encoded.
         * @throws IllegalArgumentException for a link too short, with an unknown field, or
         * with more than three fields
         */
        @JvmStatic
        fun parseLoginDataUrl(prefix: String, dataString: String): LoginUrlInfo {
            require(dataString.length >= prefix.length) { "Invalid login URL detected" }
            val values = dataString.substring(prefix.length).split("&")
            require(values.size in 1..3) { "Illegal number of login URL elements detected: ${values.size}" }
            val info = LoginUrlInfo()
            for (value in values) {
                fun field(name: String) = (name + KEY_VALUE_SEPARATOR).takeIf { value.startsWith(it) }
                    ?.let { URLDecoder.decode(value.substring(it.length), "UTF-8") }
                field("user")?.let { info.username = it }
                    ?: field("password")?.let { info.password = it }
                    ?: field("server")?.let { info.serverAddress = it }
                    ?: throw IllegalArgumentException("Illegal magic login URL element detected: $value")
            }
            return info
        }

        /** Whether both addresses are on the same host; false if either isn't a web address. */
        internal fun sameHost(url: String, other: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host ?: return false
            return host == other.toHttpUrlOrNull()?.host
        }

        /** [url] without a trailing WebDAV path, ending in "/". */
        @JvmStatic
        fun normalizeUrlSuffix(url: String): String = when {
            url.lowercase().endsWith(WEBDAV_PATH) -> normalizeUrlSuffix(url.dropLast(WEBDAV_PATH.length))
            url.endsWith("/") -> url
            else -> "$url/"
        }
    }
}
