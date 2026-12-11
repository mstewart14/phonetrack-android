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
        val data = MapData()
        // the phone's newest point comes first, as the map reads it before asking the server
        assertTrue(data.addLocal(1, "Pixel", listOf(point(1000))))
        assertNull("first request asks for everything", data.nextTsmin)

        assertTrue(data.addServer(mapOf("Pixel" to listOf(point(100), point(200), point(1000))), emptyMap()))
        assertEquals(listOf(100L, 200L, 1000L), times(data, "Pixel"))
        assertEquals(1001L, data.nextTsmin)
    }

    @Test
    fun onlyTheServerMovesTheNextRequest() {
        val data = MapData()
        data.addServer(mapOf("Pixel" to listOf(point(100))), emptyMap())
        data.addLocal(1, "Pixel", listOf(point(500)))
        assertEquals("a point not sent yet doesn't skip others' points", 101L, data.nextTsmin)
    }

    @Test
    fun samePointFromBothPlacesIsKeptOnce() {
        val data = MapData()
        data.addLocal(1, "Pixel", listOf(point(100), point(300)))
        data.addServer(mapOf("Pixel" to listOf(point(100), point(200), point(300))), emptyMap())
        assertEquals(listOf(100L, 200L, 300L), times(data, "Pixel"))
        assertFalse("nothing new", data.addLocal(1, "Pixel", listOf(point(300))))
    }

    @Test
    fun theHistoryStopsToAskThenAtTheMost() {
        val data = MapData()
        assertEquals(HistoryStep.FETCH, data.nextStep())
        // the phone's own points alone don't stop the first page
        data.addLocal(1, "Pixel", (1L..MapData.ASK_AT).map(::point))
        assertEquals(HistoryStep.FETCH, data.nextStep())
        data.pageLoaded(emptyMap())
        assertEquals(MapData.PAGE, data.historyOffset)
        assertEquals(HistoryStep.ASK, data.nextStep())
        data.keepGoing = true
        assertEquals(HistoryStep.FETCH, data.nextStep())

        data.addServer(mapOf("A" to (1L..MapData.MAX_POINTS).map(::point)), emptyMap())
        assertEquals(HistoryStep.FULL, data.nextStep())
        assertEquals(MapData.MAX_POINTS, data.size)
        assertEquals("the oldest went", MapData.MAX_POINTS.toLong(), times(data, "A").last())
        assertTrue(data.points("Pixel").first().timestamp > 1)
    }

    @Test
    fun theHistoryEndsWithAPageThatIsntFullOrComesAgain() {
        val data = MapData()
        fun page(from: Int, count: Int) = mapOf("A" to (from until from + count).map { point(it.toLong()) })
        assertEquals(MapData.Page.MORE, data.pageLoaded(page(5000, MapData.PAGE)))
        assertEquals(MapData.Page.MORE, data.pageLoaded(page(4000, MapData.PAGE)))
        assertEquals("the same again", MapData.Page.REPEATED, data.pageLoaded(page(4000, MapData.PAGE)))
        assertEquals(MapData.Page.LAST, data.pageLoaded(page(3990, 10)))
    }

    @Test
    fun afterAFailedPageOfNewPointsTheNextTryStartsAtTheSamePlace() {
        val data = MapData()
        data.addServer(mapOf("A" to listOf(point(100))), emptyMap())
        data.catchUpFrom = data.nextTsmin
        data.addServer(mapOf("A" to listOf(point(5000))), emptyMap())
        assertEquals(101L, data.nextTsmin)
        data.catchUpFrom = null
        assertEquals(5001L, data.nextTsmin)
    }

    @Test
    fun anotherFilterStartsTheHistoryOver() {
        val data = MapData(windowStart = 1000)
        data.pageLoaded(emptyMap())
        data.keepGoing = true
        data.changeWindow(null)
        assertEquals(0, data.historyOffset)
        assertFalse(data.keepGoing)
        assertEquals(1, data.generation)
    }

    @Test
    fun theJobsPointsAreReadOnce() {
        val data = MapData(windowStart = 1000)
        assertEquals(1000, data.localSince(1))
        data.addLocal(1, "Pixel", listOf(point(1500), point(2000)))
        assertEquals(2000, data.localSince(1))
        assertEquals(1000, data.localSince(2))
        data.changeWindow(null)
        assertEquals(Long.MIN_VALUE, data.localSince(1))
    }

    @Test
    fun aThinnedLineKeepsItsEndsAndCorners() {
        val straight = (0L..9_999L).map { BasicLocation(45.0, -75.0 + it * 1e-5, it, null, null, null, null, null, null, null) }
        val points = straight.toMutableList()
        points[4321] = BasicLocation(46.0, -75.0, 4321, null, null, null, null, null, null, null)
        val line = MapData.thin(points, 100)
        assertEquals(100, line.size)
        assertEquals(points.first(), line.first())
        assertEquals(points.last(), line.last())
        assertTrue(points[4321] in line)
        assertEquals("in order", line.sortedBy { it.timestamp }, line)
        assertTrue("few enough: as they are", MapData.thin(points, 10_000) === points)
    }

    @Test
    fun aLongerTimeFilterFetchesAgainAndAShorterOneDoesNot() {
        val data = MapData(windowStart = 1000)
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
        val data = MapData()
        assertFalse(data.changeWindow(null))
        assertTrue(data.changeWindow(1000))
        data.markHistoryLoaded()
        assertTrue(data.changeWindow(null))
        assertFalse(data.historyLoaded)
        assertNull(data.nextTsmin)
    }

    @Test
    fun windowStartOfATimeFilter() {
        assertNull(MapViewModel.windowStart(0, 10_000))
        assertEquals(10_000L - 3600, MapViewModel.windowStart(60, 10_000))
    }

    @Test
    fun colorsOnlyForKnownDevicesAndChangesCount() {
        val data = MapData()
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
