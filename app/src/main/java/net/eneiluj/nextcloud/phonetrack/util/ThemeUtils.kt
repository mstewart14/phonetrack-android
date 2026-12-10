package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import kotlin.math.sqrt

object ThemeUtils {

    private val defaultColor = "#0000FF".toColorInt()

    /** The app's colour (Settings), or the server's when that's chosen. */
    fun primaryColor(context: Context): Int = try {
        PreferenceManager.getDefaultSharedPreferences(context)
            .getInt(context.getString(R.string.pref_key_color), ContextCompat.getColor(context, R.color.primary))
    } catch (_: ClassCastException) {
        defaultColor
    }

    /** Light enough that black text reads better on it than white. */
    fun isBrightColor(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return sqrt(r * r * .241 + g * g * .691 + b * b * .068).toInt() >= 200
    }
}
