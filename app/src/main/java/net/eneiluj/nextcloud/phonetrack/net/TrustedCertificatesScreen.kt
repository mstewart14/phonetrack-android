package net.eneiluj.nextcloud.phonetrack.net

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import net.eneiluj.nextcloud.phonetrack.R
import java.util.Date

/**
 * Settings → Manage certificates: one row per certificate the user trusted (host, then
 * fingerprint and date). Tapping a row shows the details and lets the user stop trusting it.
 */
object TrustedCertificatesScreen {

    /** Replaces [screen]'s rows with the current trusted certificates. */
    @JvmStatic
    fun fill(screen: PreferenceGroup?) {
        if (screen == null) return
        val context = screen.context
        screen.removeAll()
        val pins = TrustedCertificates.get(context).all()
        if (pins.isEmpty()) {
            screen.addPreference(Preference(context).apply {
                summary = context.getString(R.string.trusted_certs_empty)
                isSelectable = false
                isPersistent = false
                isIconSpaceReserved = false
            })
            return
        }
        val dateFormat = DateFormat.getMediumDateFormat(context)
        for (pin in pins) {
            screen.addPreference(Preference(context).apply {
                title = pin.host
                summary = context.getString(R.string.trusted_certs_row, pin.sha256.take(23), dateFormat.format(Date(pin.acceptedAt)))
                isPersistent = false
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    activityOf(context)?.let { showDetails(it, pin) { fill(screen) } }
                    true
                }
            })
        }
    }

    /** Preferences get a themed wrapper around the activity, not the activity itself. */
    private fun activityOf(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    private fun showDetails(activity: Activity, pin: TrustedCertificates.Pin, removed: Runnable) {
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
                removed.run()
            }
            .setNegativeButton(R.string.trusted_certs_close, null)
            .show()
    }
}
