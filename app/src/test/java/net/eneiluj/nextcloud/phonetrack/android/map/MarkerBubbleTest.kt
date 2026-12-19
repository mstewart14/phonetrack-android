package net.eneiluj.nextcloud.phonetrack.android.map

import android.app.Activity
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.views.overlay.Marker
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowPopupMenu
import org.robolectric.shadows.ShadowToast
import java.util.Locale

/** The buttons in a marker's bubble. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkerBubbleTest {

    private val locale = Locale.getDefault()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val map = TrackMap(activity, null).apply { view.layout(0, 0, 1080, 1920) }

    @After
    fun cleanUp() {
        map.onDestroy()
        Locale.setDefault(locale)
        PreferenceManager.getDefaultSharedPreferences(activity).edit(commit = true) { clear() }
    }

    private fun device(name: String, lat: Double, lon: Double, speed: Double? = null): DeviceView {
        val last = BasicLocation(lat, lon, 1000, null, null, speed, 5.0, null, null, null)
        return DeviceView(name, "#ff0000", false, last, listOf(last), 1, shown = true, onMap = true)
    }

    private fun marker(name: String) =
        map.view.overlays.filterIsInstance<Marker>().single { it.title.startsWith(name) }

    private fun Marker.view(id: Int): View = infoWindow.view.findViewById(id)

    /** The text that choosing [item] in the Share menu offers to other apps. */
    @Suppress("DEPRECATION") // the typed getParcelableExtra needs Android 13
    private fun Marker.shared(item: Int): String? {
        view(R.id.bubble_share).performClick()
        val menu = ShadowPopupMenu.getLatestPopupMenu().menu
        val index = (0 until menu.size()).single { menu.getItem(it).title == activity.getString(item) }
        menu.performIdentifierAction(menu.getItem(index).itemId, 0)
        val chooser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        return send.getStringExtra(Intent.EXTRA_TEXT)
    }

    @Test
    fun positionsAreWrittenTheSameInEveryLanguage() {
        for (language in listOf("en", "de", "ar-EG", "fa")) {
            Locale.setDefault(Locale.forLanguageTag(language))
            assertEquals("49.123457, -123.100000", MarkerBubble.coordinates(49.1234567, -123.1))
            assertEquals("geo:-0.000010,7.500000?q=-0.000010,7.500000(Pixel)", MarkerBubble.geoUri(-0.00001, 7.5, "Pixel").toString())
            assertEquals(
                "https://www.openstreetmap.org/?mlat=-0.000010&mlon=7.500000#map=16/-0.000010/7.500000",
                MarkerBubble.webLink(-0.00001, 7.5),
            )
        }
    }

    @Test
    fun aNameCantBreakTheLink() {
        val uri = MarkerBubble.geoUri(1.0, 2.0, "Mom & Dad's (old) #1")
        assertEquals("geo:1.000000,2.000000?q=1.000000,2.000000(Mom%20%26%20Dad's%20%20old%20%20%231)", uri.toString())
    }

    @Test
    fun shareOffersTheTappedDevicesLinkOrCoordinates() {
        map.show(listOf(device("Pixel", 49.0, -123.0), device("Tablet", 50.0, 8.0)), null)
        marker("Pixel").showInfoWindow()
        marker("Tablet").showInfoWindow()
        assertEquals(MarkerBubble.webLink(50.0, 8.0), marker("Tablet").shared(R.string.map_position_share_link))
        assertEquals("50.000000, 8.000000", marker("Tablet").shared(R.string.map_position_share_coordinates))
        // one bubble for all
        assertTrue(!marker("Pixel").isInfoWindowShown)
    }

    @Test
    fun openAsksForAMapsApp() {
        map.show(listOf(device("Pixel", 49.0, -123.0)), null)
        marker("Pixel").showInfoWindow()
        marker("Pixel").view(R.id.bubble_open).performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("geo:49.000000,-123.000000?q=49.000000,-123.000000(Pixel)", intent.dataString)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // measures text for real
    @Config(qualifiers = "w411dp-h914dp-420dpi")
    fun theButtonsArentCutOffWithLargeText() {
        for (scale in listOf(1f, 1.5f, 2f)) {
            RuntimeEnvironment.setFontScale(scale)
            val large = Robolectric.buildActivity(Activity::class.java).setup().get()
            val bubble = LayoutInflater.from(large).inflate(R.layout.map_bubble, FrameLayout(large), false)
            bubble.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            bubble.layout(0, 0, bubble.measuredWidth, bubble.measuredHeight)
            for (id in listOf(R.id.bubble_open, R.id.bubble_share)) {
                val button = bubble.findViewById<TextView>(id)
                val row = button.parent as View
                val where = "${button.text} at $scale: $button, ${button.lineCount} lines, row ${row.width}x${row.height}"
                assertTrue(where, button.layout.height <= button.height)
                assertTrue(where, button.top >= 0 && button.bottom <= row.height && button.right <= row.width)
                if (scale < 2f) assertEquals(where, 1, button.lineCount)
            }
        }
    }

    @Test
    fun withoutAMapsAppItSaysSo() {
        shadowOf(activity.application).checkActivities(true)
        map.show(listOf(device("Pixel", 49.0, -123.0)), null)
        marker("Pixel").showInfoWindow()
        marker("Pixel").view(R.id.bubble_open).performClick()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(activity.getString(R.string.map_position_no_app), ShadowToast.getTextOfLatestToast())
    }

    private fun Marker.text() = (view(R.id.bubble_title) as TextView).text.toString()

    @Test
    fun theSettingsChooseTheDetails() {
        val key = activity.getString(R.string.pref_key_marker_details)
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        map.show(listOf(device("Pixel", 49.0, -123.0, speed = 10.0)), null)
        marker("Pixel").showInfoWindow()
        // the defaults; the test position has no altitude
        val lines = marker("Pixel").text().lines()
        assertEquals(listOf("Pixel", "49.000000, -123.000000"), listOf(lines.first(), lines.last()))
        assertEquals("name, date, time, coordinates", 4, lines.size)

        // changed in the settings, with the bubble left open on the map
        prefs.edit(commit = true) { putString(key, MarkerDetail.write(listOf(MarkerDetail.SPEED, MarkerDetail.BATTERY))) }
        map.onResume()
        assertEquals("no battery level to show", "Pixel\nSpeed: 36.00 km/h", marker("Pixel").text())

        prefs.edit(commit = true) { putString(key, "") }
        map.onResume()
        assertEquals("Pixel", marker("Pixel").text())
    }

    @Test
    fun anOpenBubbleFollowsTheDevice() {
        map.show(listOf(device("Pixel", 49.0, -123.0, speed = 1.0)), null)
        marker("Pixel").showInfoWindow()
        map.show(listOf(device("Pixel", 49.5, -123.5, speed = 10.0)), null)
        assertTrue(marker("Pixel").isInfoWindowShown)
        val text = marker("Pixel").text()
        assertTrue(text, "49.500000, -123.500000" in text)
        assertEquals(MarkerBubble.webLink(49.5, -123.5), marker("Pixel").shared(R.string.map_position_share_link))
    }
}
