package net.eneiluj.nextcloud.phonetrack.android.map

import android.content.Context
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What a marker's bubble can show under the device's name, in order; Settings → Details on the map
 * chooses which. [key] is how the choice is saved.
 */
enum class MarkerDetail(val key: String, val label: Int, val default: Boolean = false) {
    TIME("time", R.string.marker_detail_time, default = true),
    COORDINATES("coordinates", R.string.marker_detail_coordinates, default = true),
    ALTITUDE("altitude", R.string.marker_detail_altitude, default = true),
    ACCURACY("accuracy", R.string.marker_detail_accuracy),
    SPEED("speed", R.string.marker_detail_speed),
    BEARING("bearing", R.string.marker_detail_bearing),
    SATELLITES("satellites", R.string.marker_detail_satellites),
    BATTERY("battery", R.string.marker_detail_battery),
    USER_AGENT("userAgent", R.string.popup_user_agent);

    /** Its line for [position], or null if the position doesn't have it. */
    private fun line(context: Context, position: BasicLocation): String? = when (this) {
        TIME -> SimpleDateFormat("yyyy-MM-dd\nHH:mm:ss z", Locale.ROOT).format(Date(position.timestamp * 1000))
        COORDINATES -> MarkerBubble.coordinates(position.lat, position.lon)
        ALTITUDE -> position.altitude?.let { context.getString(R.string.popup_altitude_value, it) }
        ACCURACY -> position.accuracy?.let { context.getString(R.string.popup_accuracy_value, it) }
        SPEED -> position.speed?.let { context.getString(R.string.popup_speed_value, it * 3.6) }
        BEARING -> position.bearing?.let { context.getString(R.string.popup_bearing_value, it) }
        SATELLITES -> position.satellites?.let { context.getString(R.string.popup_satellites, it) }
        BATTERY -> position.battery?.let { context.getString(R.string.popup_battery_value, it) }
        USER_AGENT -> position.userAgent?.let { context.getString(R.string.popup_user_agent) + " : " + it }
    }

    companion object {
        /** The setting before anyone changes it. */
        val DEFAULT: String = write(entries.filter { it.default })

        fun parse(setting: String): List<MarkerDetail> = setting.split(',').let { keys -> entries.filter { it.key in keys } }

        fun write(details: Collection<MarkerDetail>): String = details.joinToString(",") { it.key }

        private fun shown(context: Context): List<MarkerDetail> = parse(
            PreferenceManager.getDefaultSharedPreferences(context)
                .getString(context.getString(R.string.pref_key_marker_details), null) ?: DEFAULT,
        )

        /** The bubble's text for the device [name] at [position]. */
        fun describe(context: Context, name: String, position: BasicLocation): String =
            (listOf(name) + shown(context).mapNotNull { it.line(context, position) }).joinToString("\n")
    }
}
