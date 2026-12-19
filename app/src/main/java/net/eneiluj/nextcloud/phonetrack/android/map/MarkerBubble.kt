package net.eneiluj.nextcloud.phonetrack.android.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.net.toUri
import net.eneiluj.nextcloud.phonetrack.R
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.infowindow.MarkerInfoWindow
import java.util.Locale

/**
 * The bubble a tap on a device's marker opens: its details, and buttons to open its position in
 * another app or share it. The markers share one, so only one is open at a time. The marker's
 * related object is its [DeviceView].
 */
class MarkerBubble(map: MapView) : MarkerInfoWindow(R.layout.map_bubble, map) {

    private val context: Context = map.context

    init {
        view.findViewById<View>(R.id.bubble_open).setOnClickListener { device()?.let(::open) }
        view.findViewById<View>(R.id.bubble_share).setOnClickListener { button -> device()?.let { shareMenu(button, it) } }
    }

    private fun device() = markerReference?.relatedObject as? DeviceView

    private fun open(device: DeviceView) {
        val uri = geoUri(device.last.lat, device.last.lon, device.name)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.map_position_no_app, Toast.LENGTH_LONG).show()
        }
    }

    private fun shareMenu(button: View, device: DeviceView) {
        // taken now: the device may move while the menu is open
        val (lat, lon) = device.last.lat to device.last.lon
        PopupMenu(context, button).apply {
            menu.add(0, 1, 0, R.string.map_position_share_link).setOnMenuItemClickListener {
                share(webLink(lat, lon), device.name)
                true
            }
            menu.add(0, 2, 0, R.string.map_position_share_coordinates).setOnMenuItemClickListener {
                share(coordinates(lat, lon), device.name)
                true
            }
        }.show()
    }

    private fun share(text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_TITLE, title)
        context.startActivity(Intent.createChooser(send, null))
    }

    companion object {
        /** "49.123456, -123.123456", in every language: map apps and sites read this. */
        fun coordinates(lat: Double, lon: Double): String = String.format(Locale.ROOT, "%.6f, %.6f", lat, lon)

        /** A link any browser opens, to OpenStreetMap with a pin at the position. */
        fun webLink(lat: Double, lon: Double): String = String.format(
            Locale.ROOT, "https://www.openstreetmap.org/?mlat=%1${'$'}.6f&mlon=%2${'$'}.6f#map=16/%1${'$'}.6f/%2${'$'}.6f", lat, lon,
        )

        /** A link map apps open with a pin at the position, named [label]. */
        fun geoUri(lat: Double, lon: Double, label: String): Uri {
            val point = String.format(Locale.ROOT, "%.6f,%.6f", lat, lon)
            // brackets mark where the label starts and ends
            val name = Uri.encode(label.replace('(', ' ').replace(')', ' ').trim())
            return "geo:$point?q=$point($name)".toUri()
        }
    }
}
