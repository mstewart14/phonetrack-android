package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import net.eneiluj.nextcloud.phonetrack.R
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object SupportUtil {

    private const val TAG = "SupportUtil"

    /**
     * Distance in metres between two points, by the haversine formula, also taking the
     * difference in altitude (metres) into account when both are given.
     */
    fun distance(lat1: Double, lat2: Double, lon1: Double, lon2: Double, el1: Double?, el2: Double?): Double {
        val earthRadius = 6371 // km
        val latDistance = Math.toRadians(lat2 - lat1)
        val lonDistance = Math.toRadians(lon2 - lon1)
        val a = sin(latDistance / 2) * sin(latDistance / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(lonDistance / 2) * sin(lonDistance / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        val flat = earthRadius * c * 1000
        val height = (el1 ?: 0.0) - (el2 ?: 0.0)
        return sqrt(flat * flat + height * height)
    }

    /** "hh:mm:ss", with "N days, " in front from a day up. */
    fun formatDuration(seconds: Long, context: Context): String {
        val s = abs(seconds)
        val positive = if (s >= 3600 * 24) {
            String.format(
                Locale.ENGLISH, "%d %s, %02d:%02d:%02d",
                s / (3600 * 24), context.getString(R.string.duration_days), s % (3600 * 24) / 3600, s % 3600 / 60, s % 60,
            )
        } else {
            String.format(Locale.ENGLISH, "%02d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
        }
        return if (seconds < 0) "-$positive" else positive
    }

    fun formatDistance(meters: Double): String {
        val format = DecimalFormat("#,###,###,##0.00")
        return if (meters < 1000) format.format(meters) + " m" else format.format(meters / 1000) + " km"
    }

    fun isAirplaneModeOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

    /** In doze, and not exempt from battery optimisation. */
    fun isDozing(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        return power.isDeviceIdleMode && !isIgnoringBatteryOptimizations(context)
    }

    /** Whether the app is exempt from Android's battery optimisation. */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    fun getAppVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "???"
    } catch (e: Exception) {
        Log.e(TAG, "Failed to get app version name", e)
        "???"
    }
}
