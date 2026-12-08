package net.eneiluj.nextcloud.phonetrack.android.ui

import android.app.Activity
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Android 15 and later draw apps edge to edge, under the status and navigation bars. For a
 * screen that doesn't arrange for that itself, this pads its content clear of the bars, any
 * display cutout, and the keyboard.
 */
object SystemBars {
    @JvmStatic
    fun fit(activity: Activity) {
        val content = activity.findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(content)
    }
}
