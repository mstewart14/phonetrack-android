package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R

/** What the phone's Battery Saver does to logging: by the user's setting, and by itself. */
object BatterySaver {

    /** Why tracks may have gaps while Battery Saver is on. */
    enum class Effect {
        /** The setting stops logging, except for jobs started by SMS. */
        STOPPED,
        /** The phone turns GPS off with the screen. */
        NO_GPS_SCREEN_OFF,
        /** The phone turns every location source off with the screen. */
        NO_LOCATION_SCREEN_OFF,
        /** The phone holds back location requests while the screen is off. */
        FEWER_SCREEN_OFF,
        /** Only apps in the foreground get positions; the logging service normally counts as one. */
        FOREGROUND_ONLY,
    }

    private fun power(context: Context) = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    fun isOn(context: Context): Boolean = power(context)?.isPowerSaveMode == true

    /** The user's setting: stop logging while Battery Saver is on. */
    fun stopsLogging(context: Context): Boolean = PreferenceManager.getDefaultSharedPreferences(context)
        .getBoolean(context.getString(R.string.pref_key_power_saving_awareness), false)

    /** True if the job is held back now. One started by SMS never is: the phone may be lost. */
    fun holdsBack(context: Context, jobId: Long): Boolean =
        stopsLogging(context) && isOn(context) && !SmsStartedJobs.has(context, jobId)

    /** What Battery Saver does now to the jobs that are on, [enabledJobs]; null if nothing. */
    fun effect(context: Context, enabledJobs: List<Long>): Effect? {
        if (enabledJobs.isEmpty() || !isOn(context)) return null
        if (enabledJobs.any { holdsBack(context, it) }) return Effect.STOPPED
        // Android can't tell before version 9
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return when (power(context)?.locationPowerSaveMode) {
            PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF -> Effect.NO_GPS_SCREEN_OFF
            PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF -> Effect.NO_LOCATION_SCREEN_OFF
            PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF -> Effect.FEWER_SCREEN_OFF
            PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> Effect.FOREGROUND_ONLY
            else -> null
        }
    }
}
