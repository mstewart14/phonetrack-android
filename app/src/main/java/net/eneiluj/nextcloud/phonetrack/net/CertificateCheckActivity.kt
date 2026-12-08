package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import java.net.URL

/**
 * Opened from [CertificateProblems]' notification (not exported). Connects to the server
 * itself with [ConnectionTest], so the certificate it shows is the one the server presents
 * right now, then asks with [CertificateDialog].
 */
class CertificateCheckActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        if (savedInstanceState != null || url == null || !url.startsWith("https://", ignoreCase = true)) {
            // recreated mid-check (e.g. rotated): the dialog is gone; the next failure notifies again
            finish()
            return
        }
        ConnectionTest.run(this, url, false) { ok ->
            if (ok) CertificateProblems.cancel(this, URL(url).host)
            finish()
        }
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
