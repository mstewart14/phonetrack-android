package net.eneiluj.nextcloud.phonetrack.net

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import net.eneiluj.nextcloud.phonetrack.R
import java.util.Date

/**
 * Settings → Manage certificates, in two sections: the certificates the user trusted (one
 * row per host: fingerprint and date) and the addresses allowed to use unencrypted HTTP.
 * Tapping a row shows the details and lets the user remove it.
 */
object TrustedCertificatesScreen {

    /** Replaces [screen]'s rows with the current trusted certificates and HTTP addresses. */
    @JvmStatic
    fun fill(screen: PreferenceGroup?) {
        if (screen == null) return
        val context = screen.context
        screen.removeAll()
        val refill = Runnable { fill(screen) }

        val certs = section(screen, R.string.trusted_certs_section)
        val pins = TrustedCertificates.get(context).all()
        if (pins.isEmpty()) certs.addPreference(note(context, R.string.trusted_certs_empty))
        val dateFormat = DateFormat.getMediumDateFormat(context)
        for (pin in pins) {
            certs.addPreference(row(context, pin.host,
                context.getString(R.string.trusted_certs_row, pin.sha256.take(23), dateFormat.format(Date(pin.acceptedAt))),
            ) { showDetails(it, pin, refill) })
        }

        val http = section(screen, R.string.http_allowed_section)
        val addresses = AllowedHttpAddresses.get(context).addresses().sorted()
        if (addresses.isEmpty()) http.addPreference(note(context, R.string.http_allowed_empty))
        for (address in addresses) {
            http.addPreference(row(context, address, context.getString(R.string.http_allowed_row)) {
                showHttpDetails(it, address, refill)
            })
        }
    }

    private fun section(screen: PreferenceGroup, title: Int) =
        PreferenceCategory(screen.context).apply {
            setTitle(title)
            isIconSpaceReserved = false
            isPersistent = false
        }.also { screen.addPreference(it) } // attach before adding rows

    private fun note(context: Context, text: Int) = Preference(context).apply {
        setSummary(text)
        isSelectable = false
        isPersistent = false
        isIconSpaceReserved = false
    }

    private fun row(context: Context, title: String, summary: String, onTap: (Activity) -> Unit) =
        Preference(context).apply {
            this.title = title
            this.summary = summary
            isPersistent = false
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                activityOf(context)?.let(onTap)
                true
            }
        }

    private fun showHttpDetails(activity: Activity, address: String, removed: Runnable) {
        AlertDialog.Builder(ContextThemeWrapper(activity, R.style.AppThemeDialog))
            .setTitle(address)
            .setMessage(activity.getString(R.string.http_allowed_details, address))
            .setPositiveButton(R.string.http_allowed_remove) { _, _ ->
                AllowedHttpAddresses.get(activity).remove(address)
                Toast.makeText(activity, activity.getString(R.string.http_allowed_removed, address), Toast.LENGTH_LONG).show()
                removed.run()
            }
            .setNegativeButton(R.string.trusted_certs_close, null)
            .show()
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
