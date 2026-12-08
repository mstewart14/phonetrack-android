package net.eneiluj.nextcloud.phonetrack.net

import android.app.Activity
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import net.eneiluj.nextcloud.phonetrack.R
import java.util.Date

/**
 * Settings → Manage certificates → Trusted certificates: the certificates the user approved,
 * one per host. Tapping one shows its details and lets the user stop trusting it.
 */
object TrustedCertificatesDialog {

    @JvmStatic
    fun show(activity: Activity) {
        val pins = TrustedCertificates.get(activity)
        val list = pins.all()
        val builder = AlertDialog.Builder(ContextThemeWrapper(activity, R.style.AppThemeDialog))
            .setTitle(R.string.settings_trusted_certs)
            .setNegativeButton(android.R.string.cancel, null)
        if (list.isEmpty()) {
            builder.setMessage(R.string.trusted_certs_empty).show()
            return
        }
        val dateFormat = DateFormat.getMediumDateFormat(activity)
        val items = list.map {
            activity.getString(R.string.trusted_certs_item, it.host, it.sha256.take(23), dateFormat.format(Date(it.acceptedAt)))
        }.toTypedArray()
        builder.setItems(items) { _, which -> showOne(activity, list[which]) }.show()
    }

    private fun showOne(activity: Activity, pin: TrustedCertificates.Pin) {
        val cert = pin.certificate
        val dateFormat = DateFormat.getMediumDateFormat(activity)
        AlertDialog.Builder(ContextThemeWrapper(activity, R.style.AppThemeDialog))
            .setTitle(pin.host)
            .setMessage(
                activity.getString(
                    R.string.cert_details,
                    cert.subjectX500Principal.name,
                    cert.issuerX500Principal.name,
                    dateFormat.format(cert.notBefore),
                    dateFormat.format(cert.notAfter),
                    pin.sha256,
                )
            )
            .setPositiveButton(R.string.trusted_certs_remove) { _, _ ->
                TrustedCertificates.get(activity).remove(pin.host)
                Toast.makeText(activity, activity.getString(R.string.trusted_certs_removed, pin.host), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
