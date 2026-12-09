package net.eneiluj.nextcloud.phonetrack.net

import androidx.activity.ComponentActivity
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.DialogHost
import net.eneiluj.nextcloud.phonetrack.R
import okhttp3.Request
import java.io.IOException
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
    fun run(activity: ComponentActivity, address: String?, allowHttp: Boolean, done: Done?) {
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
                val client =
                    if (http) Http.clientAllowingHttpTo(activity, root.toString()) // allowed by the caller
                    else Http.client(activity)
                // any answer means the connection (and certificate) works
                client.newCall(Request.Builder().url(root.toString()).head().build()).execute().close()
                null
            } catch (e: ServerException) {
                null // it answered (e.g. a redirect elsewhere) over a trusted connection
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
    private fun finish(activity: ComponentActivity, done: Done?, ok: Boolean, message: String) {
        if (activity.isFinishing || activity.isDestroyed) {
            done?.onDone(ok)
            return
        }
        DialogHost.show(activity) { close ->
            val dismiss: () -> Unit = {
                close()
                done?.onDone(ok)
            }
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.test_connection_title)) },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) } },
            )
        }
    }
}
