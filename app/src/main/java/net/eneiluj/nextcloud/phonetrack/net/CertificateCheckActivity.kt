package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Opened from [CertificateProblems]' notification (not exported). Connects to the server
 * itself, so the certificate it shows is the one the server presents right now, then asks
 * with [CertificateDialog].
 */
class CertificateCheckActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // recreated (e.g. rotated) mid-check: the dialog is gone; the next failure notifies again
            finish()
            return
        }
        val url = intent.getStringExtra(EXTRA_URL)
        if (url == null || !url.startsWith("https://", ignoreCase = true)) {
            finish()
            return
        }
        Thread({ check(url) }, "CertificateCheck").start()
    }

    private fun check(url: String) {
        val trust = PinningTrustManager.get(applicationContext)
        val problem = try {
            val connection = SupportUtil.getHttpURLConnection(trust, url)
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            connection.responseCode
            (connection as? HttpURLConnection)?.disconnect()
            null
        } catch (e: IOException) {
            UntrustedCertificateException.find(e) ?: run {
                main.post { done(getString(R.string.cert_check_failed, e.message ?: e.javaClass.simpleName)) }
                return
            }
        }
        main.post {
            if (problem == null) {
                CertificateProblems.cancel(this, URL(url).host)
                done(getString(R.string.cert_check_trusted, URL(url).host))
            } else {
                CertificateDialog.show(this, problem) { trusted ->
                    if (trusted) CertificateProblems.cancel(this, problem.host)
                    finish()
                }
            }
        }
    }

    private fun done(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }

    companion object {
        private const val EXTRA_URL = "url"

        @JvmStatic
        fun intent(context: Context, url: String): Intent =
            Intent(context, CertificateCheckActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
