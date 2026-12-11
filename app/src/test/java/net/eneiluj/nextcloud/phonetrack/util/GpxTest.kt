package net.eneiluj.nextcloud.phonetrack.util

import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.StringWriter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class GpxTest {

    private fun point(lat: Double, lon: Double, time: Long, alt: Double? = null, sat: Long? = null) =
        BasicLocation(lat, lon, time, null, alt, null, null, sat, null, null)

    private fun gpx(name: String, points: List<BasicLocation>) = StringWriter().also { Gpx.write(it, name, points) }.toString()

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(xml.byteInputStream()).documentElement

    @Test
    fun writesATrackWithEveryPoint() {
        val root = parse(gpx("Walk", listOf(point(51.5073219, -0.1276474, 1_700_000_000, 12.5, 7), point(51.5, -0.12, 1_700_000_060))))
        assertEquals("http://www.topografix.com/GPX/1/1", root.namespaceURI)
        assertEquals("1.1", root.getAttribute("version"))
        val points = root.getElementsByTagName("trkpt")
        assertEquals(2, points.length)
        val first = points.item(0) as Element
        assertEquals("51.5073219", first.getAttribute("lat"))
        assertEquals("-0.1276474", first.getAttribute("lon"))
        assertEquals("12.5", first.getElementsByTagName("ele").item(0).textContent)
        assertEquals("2023-11-14T22:13:20Z", first.getElementsByTagName("time").item(0).textContent)
        assertEquals("7", first.getElementsByTagName("sat").item(0).textContent)
        val second = points.item(1) as Element
        assertEquals(0, second.getElementsByTagName("ele").length)
        assertEquals(0, second.getElementsByTagName("sat").length)
    }

    @Test
    fun numbersUseADotInAnyLanguage() {
        val saved = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val xml = gpx("x", listOf(point(48.1, 11.5, 0, 519.25)))
            assertTrue(xml.contains("lat=\"48.1\" lon=\"11.5\""))
            assertTrue(xml.contains("<ele>519.25</ele>"))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun escapesTheName() {
        val root = parse(gpx("Tom & \"Jerry\" <3\u0001", emptyList()))
        assertEquals("Tom & \"Jerry\" <3", root.getElementsByTagName("name").item(0).textContent)
        assertEquals(0, root.getElementsByTagName("trkpt").length)
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("Park walk.gpx", Gpx.fileName("Park walk"))
        assertEquals("a_b_c.gpx", Gpx.fileName("a/b:c"))
        assertEquals("PhoneTrack.gpx", Gpx.fileName(" .. "))
        assertFalse(Gpx.fileName("x".repeat(300)).length > 104)
    }

    @Test
    fun rangesPickTheRightPositions() {
        val now = 1_700_000_000L
        fun at(ago: Long, run: Boolean) =
            DBLogjobLocation(ago, 1, 0.0, 0.0, now - ago, null, null, null, null, null, null, null, true, run)
        val points = listOf(at(10 * 86400, false), at(3 * 86400, false), at(2 * 3600, true), at(60, true))
        fun ids(range: GpxRange) = range.select(points, now).map { it.id }
        assertEquals(listOf(7200L, 60L), ids(GpxRange.RUN))
        assertEquals(listOf(7200L, 60L), ids(GpxRange.DAY))
        assertEquals(listOf(3 * 86400L, 7200L, 60L), ids(GpxRange.WEEK))
        assertEquals(points.map { it.id }, ids(GpxRange.ALL))
    }
}
