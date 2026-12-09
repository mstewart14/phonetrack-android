package net.eneiluj.nextcloud.phonetrack.android.ui.compose

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView

/**
 * Shows a Compose dialog over any screen, including ones still built from views (and the
 * see-through [net.eneiluj.nextcloud.phonetrack.net.CertificateCheckActivity]). The dialog is
 * hosted by a ComposeView added to the activity's content, removed again once [content] calls
 * the close function it is given.
 */
object DialogHost {

    fun show(activity: ComponentActivity, content: @Composable (close: () -> Unit) -> Unit) {
        val view = ComposeView(activity)
        val open = mutableStateOf(true)
        val close = {
            open.value = false
            (view.parent as? ViewGroup)?.let { parent -> parent.post { parent.removeView(view) } }
            Unit
        }
        view.setContent { PhoneTrackTheme { if (open.value) content(close) } }
        // addContentView also sets up the lifecycle owners a ComposeView needs
        activity.addContentView(view, ViewGroup.LayoutParams(0, 0))
    }
}
