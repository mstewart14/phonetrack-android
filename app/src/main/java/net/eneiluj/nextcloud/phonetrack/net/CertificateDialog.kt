package net.eneiluj.nextcloud.phonetrack.net

import android.app.Activity
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import net.eneiluj.nextcloud.phonetrack.R
import java.security.cert.X509Certificate

/**
 * Shows a certificate the server presented and asks whether to trust it for that host.
 * Only ever shown in the foreground, from the screen that made the connection.
 */
object CertificateDialog {

    fun interface Decision {
        /** Called once, on the UI thread. [trusted] means the certificate is now pinned. */
        fun onDecision(trusted: Boolean)
    }

    @JvmStatic
    fun show(activity: Activity, problem: UntrustedCertificateException, decision: Decision) {
        if (activity.isFinishing || activity.isDestroyed) {
            decision.onDecision(false)
            return
        }
        val cert = problem.certificate
        val (title, intro) = when (problem.reason) {
            UntrustedCertificateException.Reason.UNKNOWN -> R.string.cert_title_unknown to R.string.cert_intro_unknown
            UntrustedCertificateException.Reason.CHANGED -> R.string.cert_title_changed to R.string.cert_intro_changed
            UntrustedCertificateException.Reason.NOT_VALID_NOW -> R.string.cert_title_not_valid to R.string.cert_intro_not_valid
        }
        val message = buildString {
            append(activity.getString(intro, problem.host))
            append("\n\n")
            append(details(activity, cert))
            problem.pinned?.takeIf { problem.reason == UntrustedCertificateException.Reason.CHANGED }?.let {
                append("\n\n")
                append(activity.getString(R.string.cert_previous, TrustedCertificates.sha256(it)))
            }
        }

        var answered = false
        fun answer(trusted: Boolean) {
            if (!answered) {
                answered = true
                decision.onDecision(trusted)
            }
        }

        val builder = AlertDialog.Builder(ContextThemeWrapper(activity, R.style.AppThemeDialog))
            .setTitle(title)
            .setMessage(message)
            .setOnDismissListener { answer(false) }
        if (problem.reason == UntrustedCertificateException.Reason.NOT_VALID_NOW) {
            builder.setPositiveButton(android.R.string.ok) { _, _ -> answer(false) }
        } else {
            builder.setPositiveButton(R.string.cert_trust) { _, _ ->
                TrustedCertificates.get(activity).trust(problem.host, cert)
                answer(true)
            }
            builder.setNegativeButton(android.R.string.cancel) { _, _ -> answer(false) }
        }
        builder.show()
    }

    private fun details(activity: Activity, cert: X509Certificate): String {
        val dateFormat = DateFormat.getMediumDateFormat(activity)
        return activity.getString(
            R.string.cert_details,
            cert.subjectX500Principal.name,
            cert.issuerX500Principal.name,
            dateFormat.format(cert.notBefore),
            dateFormat.format(cert.notAfter),
            TrustedCertificates.sha256(cert),
        )
    }
}
