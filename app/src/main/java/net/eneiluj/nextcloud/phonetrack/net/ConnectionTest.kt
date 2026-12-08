package net.eneiluj.nextcloud.phonetrack.net

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Connects to a server to check that it can be reached and that its certificate is trusted,
 * asking with [CertificateDialog] if it isn't. Only the server's root is requested, so testing
 * a logging job's address never sends or logs anything.
 *
 * Used by the job editors' "Test connection" button and by [CertificateCheckActivity].
 */
object ConnectionTest {
    private const val TAG = "ConnectionTest"

    fun interface Done {
        /** On the UI thread. [ok]: the server answered and its certificate is trusted. */
        fun onDone(ok: Boolean)
    }

    /**
     * @param allowHttp whether plain HTTP may be used for this test: the job editor passes its
     *   checkbox, which may not have been saved yet.
     */
    @JvmStatic
    fun run(activity: Activity, address: String?, allowHttp: Boolean, done: Done?) {
        val main = Handler(Looper.getMainLooper())
        val url = try {
            URL(address?.trim())
        } catch (e: Exception) {
            finish(activity, done, false, activity.getString(R.string.test_connection_failed, address ?: "", e.message ?: ""))
            return
        }
        val label = if (url.port == -1) url.host else "${url.host}:${url.port}"
        val root = URL(url.protocol, url.host, url.port, "/")
        val http = url.protocol.equals("http", ignoreCase = true)
        if (http && !allowHttp) {
            finish(activity, done, false, activity.getString(R.string.http_not_allowed))
            return
        }
        Thread({
            val result: Any? = try {
                val connection =
                    if (http) root.openConnection() as HttpURLConnection // allowed by the caller
                    else SupportUtil.getHttpURLConnection(PinningTrustManager.get(activity), root.toString())
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.instanceFollowRedirects = false
                connection.responseCode // any answer means the connection (and certificate) works
                connection.disconnect()
                null
            } catch (e: IOException) {
                UntrustedCertificateException.find(e) ?: e
            }
            main.post {
                when (result) {
                    null -> finish(activity, done, true, activity.getString(R.string.test_connection_ok, label))
                    is UntrustedCertificateException -> CertificateDialog.show(activity, result) { trusted ->
                        if (trusted) run(activity, address, allowHttp, done) // connect again with the new pin
                        else done?.onDone(false)
                    }
                    is Exception -> {
                        Log.w(TAG, "Test connection to $label failed", result)
                        finish(
                            activity, done, false,
                            activity.getString(R.string.test_connection_failed, label, result.message ?: result.javaClass.simpleName),
                        )
                    }
                }
            }
        }, "ConnectionTest").start()
    }

    /** Shows the result in a dialog (a toast cuts long messages off); [done] runs when it's closed. */
    private fun finish(activity: Activity, done: Done?, ok: Boolean, message: String) {
        if (activity.isFinishing || activity.isDestroyed) {
            done?.onDone(ok)
            return
        }
        AlertDialog.Builder(ContextThemeWrapper(activity, R.style.AppThemeDialog))
            .setTitle(R.string.test_connection_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { done?.onDone(ok) }
            .show()
    }
}
