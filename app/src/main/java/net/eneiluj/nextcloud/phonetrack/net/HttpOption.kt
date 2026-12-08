package net.eneiluj.nextcloud.phonetrack.net

import android.view.ContextThemeWrapper
import android.view.View
import android.widget.CompoundButton
import androidx.appcompat.app.AlertDialog
import net.eneiluj.nextcloud.phonetrack.R
import java.net.URL

/**
 * The "Allow unencrypted connection (HTTP)" checkbox on the login and job screens. It's only
 * shown for an http:// address, and ticking it asks for confirmation with a warning first.
 * The choice is saved per address by [save] when the screen saves.
 */
object HttpOption {

    fun interface UrlSource {
        fun currentUrl(): String?
    }

    /** Sets up [checkBox]; call [refresh] whenever the address changes. */
    @JvmStatic
    fun bind(checkBox: CompoundButton, url: UrlSource) {
        val listener = CompoundButton.OnCheckedChangeListener { button, checked ->
            if (!checked) return@OnCheckedChangeListener
            val host = host(url.currentUrl())
            AlertDialog.Builder(ContextThemeWrapper(button.context, R.style.AppThemeDialog))
                .setTitle(R.string.http_allow_warning_title)
                .setMessage(button.context.getString(R.string.http_allow_warning, host))
                .setPositiveButton(R.string.http_allow_confirm, null)
                .setNegativeButton(android.R.string.cancel) { _, _ -> button.isChecked = false }
                .setOnCancelListener { button.isChecked = false }
                .show()
        }
        checkBox.setTag(R.id.tag_http_option, listener)
        load(checkBox, url.currentUrl())
    }

    /** Sets the box from the saved choice for [url] (no warning) and shows or hides it. */
    @JvmStatic
    fun load(checkBox: CompoundButton, url: String?) {
        val listener = checkBox.getTag(R.id.tag_http_option) as? CompoundButton.OnCheckedChangeListener
        checkBox.setOnCheckedChangeListener(null)
        checkBox.isChecked = url != null && AllowedHttpAddresses.isHttp(url) &&
            AllowedHttpAddresses.get(checkBox.context).isAllowed(url)
        checkBox.setOnCheckedChangeListener(listener)
        refresh(checkBox, url)
    }

    /** Shows the checkbox only for http:// addresses. */
    @JvmStatic
    fun refresh(checkBox: CompoundButton, url: String?) {
        checkBox.visibility = if (AllowedHttpAddresses.isHttp(url)) View.VISIBLE else View.GONE
    }

    /** True if [url] can be used: https://, or http:// with the box ticked. */
    @JvmStatic
    fun isAcceptable(checkBox: CompoundButton, url: String?): Boolean =
        !AllowedHttpAddresses.isHttp(url) || checkBox.isChecked

    /** Saves the choice for [url]'s address (only meaningful for http://). */
    @JvmStatic
    fun save(checkBox: CompoundButton, url: String?) {
        if (url != null && AllowedHttpAddresses.isHttp(url)) {
            AllowedHttpAddresses.get(checkBox.context).set(url, checkBox.isChecked)
        }
    }

    private fun host(url: String?): String = try {
        URL(url).let { if (it.port == -1) it.host else "${it.host}:${it.port}" }
    } catch (e: Exception) {
        url ?: ""
    }
}
