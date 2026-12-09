package net.eneiluj.nextcloud.phonetrack.android.ui.compose

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrack
import net.eneiluj.nextcloud.phonetrack.util.ThemeUtils

/**
 * The app's Material 3 theme for Compose screens: the colour chosen in the settings (or
 * the server's) as primary, and the app's own dark-theme setting rather than the system's.
 */
@Composable
fun PhoneTrackTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = remember(context) { colorScheme(context) }
    MaterialTheme(colorScheme = colors, content = content)
}

internal fun colorScheme(context: Context): ColorScheme =
    colorScheme(Color(ThemeUtils.primaryColor(context)), PhoneTrack.getAppTheme(context))

internal fun colorScheme(chosen: Color, dark: Boolean): ColorScheme {
    // a black (or nearly) choice would vanish on the dark background; the old screens used dark grey
    val primary = if (dark && chosen.luminance() < 0.02f) Color(0xFF444444) else chosen
    val onPrimary = if (primary.luminance() > 0.5f) Color.Black else Color.White
    return if (dark) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primary,
            onPrimaryContainer = onPrimary,
            secondary = primary,
            onSecondary = onPrimary,
            background = DarkBackground,
            surface = DarkBackground,
            surfaceContainer = DarkSurface,
            surfaceContainerHigh = DarkSurface,
            surfaceContainerHighest = DarkSurface,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primary,
            onPrimaryContainer = onPrimary,
            secondary = primary,
            onSecondary = onPrimary,
            background = Color.White,
            surface = Color.White,
        )
    }
}

// the background the old screens used in the dark theme (bg_normal_dark_theme)
private val DarkBackground = Color(0xFF222222)
private val DarkSurface = Color(0xFF2E2E2E)
