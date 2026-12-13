package net.eneiluj.nextcloud.phonetrack.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivatePlaceTest {

    private val home = PrivatePlace(1, "Home", 49.25, -123.1, 150)
    private val work = PrivatePlace(2, "Work", 49.28, -123.12, 300)

    /** A point [metres] north of [place]'s centre. */
    private fun north(place: PrivatePlace, metres: Double) = place.lat + metres / 111_195.0

    @Test
    fun distancesAreInMetres() {
        assertEquals(0.0, home.distanceTo(home.lat, home.lon), 0.001)
        assertEquals(100.0, home.distanceTo(north(home, 100.0), home.lon), 0.5)
        // Vancouver to Seattle, about 190 km
        assertEquals(190_000.0, home.distanceTo(47.61, -122.33), 5_000.0)
    }

    @Test
    fun aPositionThatCouldBeInsideCountsAsInside() {
        assertTrue(home.mayContain(north(home, 149.0), home.lon, null))
        assertFalse(home.mayContain(north(home, 160.0), home.lon, null))
        // 160 m away, but give or take 20 m: it may be inside
        assertTrue(home.mayContain(north(home, 160.0), home.lon, 20.0))
        assertFalse(home.mayContain(north(home, 200.0), home.lon, 20.0))
        // a negative accuracy is no accuracy
        assertFalse(home.mayContain(north(home, 160.0), home.lon, -50.0))
    }

    @Test
    fun theFirstPlaceAPositionMayBeIn() {
        val places = listOf(home, work)
        assertEquals(work, PrivatePlace.covering(places, work.lat, work.lon, 5.0))
        assertEquals(home, PrivatePlace.covering(places, home.lat, home.lon, null))
        assertNull(PrivatePlace.covering(places, 48.0, -123.0, 50.0))
        assertNull(PrivatePlace.covering(emptyList(), home.lat, home.lon, 0.0))
    }

    // a strip of land along a river: 1 km east-west, 200 m north-south
    private val dLat = 200 / 111_195.0
    private val dLon = 1000 / (111_195.0 * kotlin.math.cos(Math.toRadians(49.25)))
    private val strip = PrivatePlace.ofOutline(
        3, "Strip",
        listOf(LatLon(49.25, -123.1), LatLon(49.25, -123.1 + dLon), LatLon(49.25 + dLat, -123.1 + dLon), LatLon(49.25 + dLat, -123.1)),
    )

    @Test
    fun anOutlineCoversWhatsInsideIt() {
        val midLat = 49.25 + dLat / 2
        assertTrue(strip.mayContain(midLat, -123.1 + dLon / 2, null))
        assertTrue(strip.mayContain(midLat, -123.1 + dLon * 0.95, 5.0))
        // 300 m south of the strip (on the river): outside, though within the strip's radius
        val south = 49.25 - 300 / 111_195.0
        assertTrue(strip.distanceTo(south, -123.1 + dLon / 2) < strip.radius)
        assertFalse(strip.mayContain(south, -123.1 + dLon / 2, 20.0))
        // 30 m south of the edge: inside only if it could be, given the accuracy
        val near = 49.25 - 30 / 111_195.0
        assertFalse(strip.mayContain(near, -123.1 + dLon / 2, 10.0))
        assertTrue(strip.mayContain(near, -123.1 + dLon / 2, 40.0))
    }

    @Test
    fun anOutlinesCentreAndRadiusReachEveryCorner() {
        assertEquals(49.25 + dLat / 2, strip.lat, 1e-9)
        assertEquals(-123.1 + dLon / 2, strip.lon, 1e-9)
        assertEquals(510.0, strip.radius.toDouble(), 2.0) // half the diagonal
        assertTrue(strip.isOutline)
        assertFalse(home.isOutline)
    }

    @Test
    fun cornersAreStoredAsText() {
        val corners = listOf(LatLon(49.25, -123.1), LatLon(49.2512345, -123.0987654))
        assertEquals("49.2500000,-123.1000000;49.2512345,-123.0987654", PrivatePlace.encode(corners))
        assertEquals(corners, PrivatePlace.decode(PrivatePlace.encode(corners)))
        assertNull(PrivatePlace.encode(emptyList()))
        assertNull(PrivatePlace.decode(""))
        assertNull(PrivatePlace.decode("49.2,-123.1;oops"))
        assertNull(PrivatePlace.decode("49.2"))
    }
}
