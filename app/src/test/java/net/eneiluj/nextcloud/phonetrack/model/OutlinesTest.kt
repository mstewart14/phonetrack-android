package net.eneiluj.nextcloud.phonetrack.model

import org.junit.Assert.assertEquals
import org.junit.Test

class OutlinesTest {

    private val a = LatLon(0.0, 0.0)
    private val b = LatLon(0.0, 2.0)
    private val c = LatLon(2.0, 2.0)
    private val d = LatLon(2.0, 0.0)
    private val square = listOf(a, b, c, d)

    @Test
    fun cornersAreAddedMovedAndRemoved() {
        assertEquals(listOf(a, b, c), Outlines.added(listOf(a, b), c))
        val e = LatLon(3.0, 3.0)
        assertEquals(listOf(a, b, e, d), Outlines.moved(square, 2, e))
        assertEquals(listOf(a, c, d), Outlines.removed(square, 1))
        // a corner that isn't there changes nothing
        assertEquals(square, Outlines.moved(square, 4, e))
        assertEquals(square, Outlines.removed(square, -1))
    }

    @Test
    fun aCornerGoesIntoTheEdgeItWasDraggedFrom() {
        val e = LatLon(1.0, 3.0)
        assertEquals(listOf(a, b, e, c, d), Outlines.inserted(square, 1, e))
        // the closing edge, from the last corner back to the first
        assertEquals(listOf(a, b, c, d, e), Outlines.inserted(square, 3, e))
        assertEquals(square, Outlines.inserted(square, 4, e))
    }

    @Test
    fun eachEdgeHasAMiddle() {
        assertEquals(listOf(LatLon(0.0, 1.0), LatLon(1.0, 2.0), LatLon(2.0, 1.0), LatLon(1.0, 0.0)), Outlines.midpoints(square))
        assertEquals(listOf(LatLon(0.0, 1.0)), Outlines.midpoints(listOf(a, b)))
        assertEquals(emptyList<LatLon>(), Outlines.midpoints(listOf(a)))
    }
}
