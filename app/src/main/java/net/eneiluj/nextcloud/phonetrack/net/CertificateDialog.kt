package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.DialogHost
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
    fun show(activity: ComponentActivity, problem: UntrustedCertificateException, decision: Decision) {
        if (activity.isFinishing || activity.isDestroyed) {
            decision.onDecision(false)
            return
        }
        val message = message(activity, problem)
        DialogHost.show(activity) { close ->
            CertificatePrompt(
                problem = problem,
                message = message,
                onTrust = {
                    TrustedCertificates.get(activity).trust(problem.host, problem.certificate)
                    close()
                    decision.onDecision(true)
                },
                onRefuse = {
                    close()
                    decision.onDecision(false)
                },
            )
        }
    }

    /** The explanation, the certificate's details, and for a change the fingerprint trusted before. */
    fun message(context: Context, problem: UntrustedCertificateException): String = buildString {
        append(context.getString(intro(problem.reason), problem.host))
        append("\n\n")
        append(details(context, problem.certificate))
        problem.pinned?.takeIf { problem.reason == UntrustedCertificateException.Reason.CHANGED }?.let {
            append("\n\n")
            append(context.getString(R.string.cert_previous, TrustedCertificates.sha256(it)))
        }
    }

    fun title(reason: UntrustedCertificateException.Reason): Int = when (reason) {
        UntrustedCertificateException.Reason.UNKNOWN -> R.string.cert_title_unknown
        UntrustedCertificateException.Reason.CHANGED -> R.string.cert_title_changed
        UntrustedCertificateException.Reason.NOT_VALID_NOW -> R.string.cert_title_not_valid
    }

    private fun intro(reason: UntrustedCertificateException.Reason): Int = when (reason) {
        UntrustedCertificateException.Reason.UNKNOWN -> R.string.cert_intro_unknown
        UntrustedCertificateException.Reason.CHANGED -> R.string.cert_intro_changed
        UntrustedCertificateException.Reason.NOT_VALID_NOW -> R.string.cert_intro_not_valid
    }

    private fun details(context: Context, cert: X509Certificate): String {
        val dateFormat = DateFormat.getMediumDateFormat(context)
        return context.getString(
            R.string.cert_details,
            cert.subjectX500Principal.name,
            cert.issuerX500Principal.name,
            dateFormat.format(cert.notBefore),
            dateFormat.format(cert.notAfter),
            TrustedCertificates.sha256(cert),
        )
    }
}

/**
 * The question itself. A certificate that isn't valid now can't be trusted, so it only gets OK.
 * Dismissing (back, tapping outside) counts as refusing.
 */
@Composable
fun CertificatePrompt(
    problem: UntrustedCertificateException,
    message: String,
    onTrust: () -> Unit,
    onRefuse: () -> Unit,
) {
    val canTrust = problem.reason != UntrustedCertificateException.Reason.NOT_VALID_NOW
    AlertDialog(
        onDismissRequest = onRefuse,
        title = { Text(stringResource(CertificateDialog.title(problem.reason))) },
        text = {
            // the fingerprint is long: let it scroll, and be copied to compare
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(message) }
            }
        },
        confirmButton = {
            if (canTrust) {
                TextButton(onClick = onTrust) { Text(stringResource(R.string.cert_trust)) }
            } else {
                TextButton(onClick = onRefuse) { Text(stringResource(android.R.string.ok)) }
            }
        },
        dismissButton = if (canTrust) {
            { TextButton(onClick = onRefuse) { Text(stringResource(android.R.string.cancel)) } }
        } else null,
    )
}
