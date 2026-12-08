package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.ServerException
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** The login check and server address helpers. */
object PhoneTrackClientUtil {
    private const val TAG = "PhoneTrackClientUtil"

    enum class LoginStatus(@StringRes @JvmField val str: Int) {
        OK(0),
        AUTH_FAILED(R.string.error_username_password_invalid),
        CONNECTION_FAILED(R.string.error_io),
        NO_NETWORK(R.string.error_no_network),
        JSON_FAILED(R.string.error_json),
        SERVER_FAILED(R.string.error_server),
        SSO_TOKEN_MISMATCH(R.string.error_token_mismatch),
        CERTIFICATE_UNTRUSTED(R.string.error_certificate_untrusted),
    }

    /** True if [url] is plain http:// (not https://). */
    @JvmStatic
    fun isHttp(url: String?): Boolean = url != null && url.length > 4 && url.startsWith("http") && url[4] != 's'

    /**
     * Strips the API part from the path of a given URL, handles a missing trailing slash and a
     * missing protocol (https:// is assumed).
     */
    @JvmStatic
    fun formatURL(address: String): String {
        var url = address
        if (!url.endsWith("/")) url += "/"
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        for (suffix in listOf("phonetrack/", "v0.2/", "api/", "phonetrack/", "apps/", "index.php/")) {
            if (url.endsWith(suffix)) url = url.substring(0, url.length - suffix.length)
        }
        return url
    }

    /**
     * Whether [username] and [password] log in to the Nextcloud server at [url] (ending with "/").
     * Throws [UntrustedCertificateException] so the login screen can show the certificate and ask.
     */
    @JvmStatic
    @Throws(UntrustedCertificateException::class)
    fun isValidLogin(context: Context, url: String, username: String, password: String): LoginStatus =
        isValidLogin(Http.client(context), url, username, password)

    @Throws(UntrustedCertificateException::class)
    fun isValidLogin(http: OkHttpClient, url: String, username: String, password: String): LoginStatus {
        val request = try {
            Request.Builder().url(url + "index.php/apps/files/")
                .header("Authorization", Credentials.basic(username, password))
                .build()
        } catch (e: IllegalArgumentException) { // not a valid address
            Log.e(TAG, "Bad address", e)
            return LoginStatus.CONNECTION_FAILED
        }
        return try {
            http.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> LoginStatus.OK
                    in 401..403 -> LoginStatus.AUTH_FAILED
                    else -> LoginStatus.SERVER_FAILED
                }
            }
        } catch (e: ServerException) { // e.g. a redirect to another server
            Log.e(TAG, "Exception", e)
            LoginStatus.SERVER_FAILED
        } catch (e: IOException) {
            UntrustedCertificateException.find(e)?.let { throw it }
            Log.e(TAG, "Exception", e)
            LoginStatus.CONNECTION_FAILED
        }
    }
}
