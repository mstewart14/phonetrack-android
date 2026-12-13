package net.eneiluj.nextcloud.phonetrack.model

/** Changes to an outline's corners, as the place editor makes them; each returns a new list. */
object Outlines {

    /** [corners] with a new corner at the end. */
    fun added(corners: List<LatLon>, point: LatLon): List<LatLon> = corners + point

    /** [corners] with corner [index] moved to [point]. */
    fun moved(corners: List<LatLon>, index: Int, point: LatLon): List<LatLon> =
        if (index !in corners.indices) corners else corners.toMutableList().also { it[index] = point }

    /** [corners] with a new corner on edge [edge], the one from corner [edge] to the next. */
    fun inserted(corners: List<LatLon>, edge: Int, point: LatLon): List<LatLon> =
        if (edge !in corners.indices) corners else corners.toMutableList().also { it.add(edge + 1, point) }

    /** [corners] without corner [index]. */
    fun removed(corners: List<LatLon>, index: Int): List<LatLon> =
        if (index !in corners.indices) corners else corners.filterIndexed { i, _ -> i != index }

    /**
     * The middle of each edge, by edge number: the last corner joins the first once there are
     * three. Two corners have one edge; fewer have none.
     */
    fun midpoints(corners: List<LatLon>): List<LatLon> {
        val edges = when {
            corners.size >= 3 -> corners.size
            corners.size == 2 -> 1
            else -> 0
        }
        return (0 until edges).map { i ->
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            LatLon((a.lat + b.lat) / 2, (a.lon + b.lon) / 2)
        }
    }
}
