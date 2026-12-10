package net.eneiluj.nextcloud.phonetrack.android.map

import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDataTest {

    @Test
    fun devicesWithoutAColourEachGetADifferentOne() {
        val chosen = mapOf("c" to "#123456")
        val server = mapOf("b" to "#abcdef")
        val colors = MapData.colors(listOf("a", "b", "c", "d"), chosen::get, server::get)
        assertEquals("#123456", colors["c"]) // chosen on the phone wins
        assertEquals("#abcdef", colors["b"])
        assertEquals(MapData.PALETTE[0], colors["a"])
        assertEquals(MapData.PALETTE[1], colors["d"])
    }

    private fun point(time: Long) = BasicLocation(45.0, -75.0, time, null, null, null, null, null, null, null)
    private fun times(data: MapData, device: String) = data.points(device).map { it.timestamp }

    @Test
    fun thePhonesOwnPointsDontHideTheServerHistory() {
        val data = MapData(300)
        // the phone's newest point comes first, as the map reads it before asking the server
        assertTrue(data.addLocal("Pixel", listOf(point(1000))))
        assertNull("first request asks for everything", data.nextTsmin)

        assertTrue(data.addServer(mapOf("Pixel" to listOf(point(100), point(200), point(1000))), emptyMap()))
        assertEquals(listOf(100L, 200L, 1000L), times(data, "Pixel"))
        assertEquals(1001L, data.nextTsmin)
    }

    @Test
    fun onlyTheServerMovesTheNextRequest() {
        val data = MapData(300)
        data.addServer(mapOf("Pixel" to listOf(point(100))), emptyMap())
        data.addLocal("Pixel", listOf(point(500)))
        assertEquals("a point not sent yet doesn't skip others' points", 101L, data.nextTsmin)
    }

    @Test
    fun samePointFromBothPlacesIsKeptOnce() {
        val data = MapData(300)
        data.addLocal("Pixel", listOf(point(100), point(300)))
        data.addServer(mapOf("Pixel" to listOf(point(100), point(200), point(300))), emptyMap())
        assertEquals(listOf(100L, 200L, 300L), times(data, "Pixel"))
        assertFalse("nothing new", data.addLocal("Pixel", listOf(point(300))))
    }

    @Test
    fun keepsTheNewestPointsUpToTheLimit() {
        val data = MapData(3)
        data.addServer(mapOf("A" to (1L..5L).map(::point)), emptyMap())
        assertEquals(listOf(3L, 4L, 5L), times(data, "A"))

        data.changeLimit(2)
        assertEquals(listOf(4L, 5L), times(data, "A"))
        assertEquals("a lower limit keeps the position", 6L, data.nextTsmin)

        data.changeLimit(10)
        assertTrue("a higher limit fetches the history again", data.points("A").isEmpty())
        assertNull(data.nextTsmin)
    }

    @Test
    fun aTimeFilterFetchesItsWholeWindowNotJustTheLimit() {
        val data = MapData(3, windowStart = 1000)
        assertEquals("before anything arrives, ask from the window's start", 1000L, data.nextTsmin)
        assertEquals(MapData.WINDOW_CAP, data.keep)
        data.addServer(mapOf("A" to (1001L..1005L).map(::point)), emptyMap())
        assertEquals("the max points setting doesn't cut the window", 5, data.points("A").size)
        assertEquals(1006L, data.nextTsmin)
        assertFalse("max points doesn't matter with a time filter", data.changeLimit(50))
        assertEquals(5, data.points("A").size)
    }

    @Test
    fun aLongerTimeFilterFetchesAgainAndAShorterOneDoesNot() {
        val data = MapData(300, windowStart = 1000)
        data.addServer(mapOf("A" to listOf(point(1500))), emptyMap())
        data.markHistoryLoaded()

        assertFalse("shorter: what's there covers it", data.changeWindow(2000))
        assertTrue(data.historyLoaded)
        assertEquals("the fetched history still starts at 1000", 1000L, data.windowStart)
        assertFalse("back to the first filter needs nothing new", data.changeWindow(1000))

        assertTrue("longer: fetch again", data.changeWindow(500))
        assertFalse(data.historyLoaded)
        assertTrue(data.points("A").isEmpty())
        assertEquals(500L, data.nextTsmin)
    }

    @Test
    fun switchingBetweenAllAndATimeFilterFetchesAgain() {
        val data = MapData(300)
        assertFalse(data.changeWindow(null))
        assertTrue(data.changeWindow(1000))
        data.markHistoryLoaded()
        assertTrue(data.changeWindow(null))
        assertFalse(data.historyLoaded)
        assertNull(data.nextTsmin)
        assertEquals(300, data.keep)
    }

    @Test
    fun windowStartOfATimeFilter() {
        assertNull(MapViewModel.windowStart(0, 10_000))
        assertEquals(10_000L - 3600, MapViewModel.windowStart(60, 10_000))
    }

    @Test
    fun colorsOnlyForKnownDevicesAndChangesCount() {
        val data = MapData(300)
        assertFalse(data.addServer(emptyMap(), mapOf("Ghost" to "#ff0000")))
        data.addServer(mapOf("A" to listOf(point(1))), mapOf("A" to "#ff0000"))
        assertEquals("#ff0000", data.color("A"))
        assertFalse(data.addServer(mapOf("A" to listOf(point(1))), mapOf("A" to "#ff0000")))
        assertTrue(data.addServer(mapOf("A" to listOf(point(1))), mapOf("A" to "#00ff00")))
    }

    @Test
    fun recentKeepsTheLastMinutes() {
        val points = listOf(point(0), point(3000), point(3500), point(3600))
        assertEquals(points, MapData.recent(points, 0, 3600))
        assertEquals(listOf(3000L, 3500L, 3600L), MapData.recent(points, 10, 3600).map { it.timestamp })
    }

    @Test
    fun buttonRules() {
        val start = MapOptions(myPosition = true, followMe = false, autoZoom = true)
        val following = start.toggleFollowMe()
        assertTrue(following.followMe && following.myPosition && !following.autoZoom)
        assertFalse("automatic zoom stops following", following.toggleAutoZoom().followMe)
        assertFalse("hiding my position stops following", following.toggleMyPosition().followMe)
        assertEquals(start.copy(myPosition = false), start.toggleMyPosition())

        assertEquals(MapOptions(myPosition = false, followMe = false), MapOptions(myPosition = false, followMe = true).consistent())
        assertEquals(MapOptions(followMe = true, autoZoom = false), MapOptions(followMe = true, autoZoom = true).consistent())
    }
}

class TimeUnitChoiceTest {
    @Test
    fun timeFilterShowsInTheLargestWholeUnit() {
        assertEquals(90 to TimeUnitChoice.MINUTES, TimeUnitChoice.largestFor(90))
        assertEquals(2 to TimeUnitChoice.HOURS, TimeUnitChoice.largestFor(120))
        assertEquals(7 to TimeUnitChoice.DAYS, TimeUnitChoice.largestFor(7 * 24 * 60))
        assertEquals(0 to TimeUnitChoice.MINUTES, TimeUnitChoice.largestFor(0))
    }
}
