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
}
