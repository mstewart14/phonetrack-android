package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R

/** The jump filter's settings. */
object JumpLimits {
    /** 70 m/s */
    const val DEFAULT_MAX_KMH = 252
    const val DEFAULT_MAX_ACCELERATION = 4
    val KMH_RANGE = 20..5000
    val ACCELERATION_RANGE = 1..100

    /** The number in [text] if it's a whole one in [range]. */
    fun parse(text: String?, range: IntRange): Int? =
        text?.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()?.takeIf { it in range }

    /** The limits in the settings, or null if positions aren't checked. */
    fun limits(context: Context): JumpFilter.Limits? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(context.getString(R.string.pref_key_jump_filter), true)) return null
        val kmh = parse(prefs.getString(context.getString(R.string.pref_key_jump_max_speed), null), KMH_RANGE)
        val acceleration = parse(prefs.getString(context.getString(R.string.pref_key_jump_max_acceleration), null), ACCELERATION_RANGE)
        return JumpFilter.Limits((kmh ?: DEFAULT_MAX_KMH) / 3.6, (acceleration ?: DEFAULT_MAX_ACCELERATION).toDouble())
    }
}
