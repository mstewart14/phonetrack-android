package net.eneiluj.nextcloud.phonetrack.model

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the map, in degrees. */
data class LatLon(val lat: Double, val lon: Double)

/**
 * A place kept out of the history, such as home or work: a job that leaves private places out
 * neither stores nor sends a position that may be inside it.
 *
 * A place is a circle of [radius] metres around [lat], [lon], or, with an [outline] (three
 * corners or more), the shape it draws; then [lat], [lon] is the corners' middle and [radius]
 * reaches the farthest corner.
 */
data class PrivatePlace(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    /** In metres. */
    val radius: Int,
    val outline: List<LatLon>? = null,
) {
    val isOutline: Boolean get() = (outline?.size ?: 0) >= 3

    /** Metres from the centre to a point. */
    fun distanceTo(lat: Double, lon: Double): Double = metres(this.lat, this.lon, lat, lon)

    /**
     * True if a position [accuracy] metres either way could be inside: a fuzzy position near the
     * edge counts as inside, so the place stays private.
     */
    fun mayContain(lat: Double, lon: Double, accuracy: Double?): Boolean {
        val slack = accuracy?.coerceAtLeast(0.0) ?: 0.0
        if (distanceTo(lat, lon) - slack > radius) return false
        val corners = outline?.takeIf { isOutline } ?: return true
        return inside(corners, lat, lon) || distanceToEdge(corners, lat, lon) <= slack
    }

    companion object {
        const val DEFAULT_RADIUS = 150
        const val MIN_RADIUS = 50
        const val MAX_RADIUS = 2000

        private const val EARTH_RADIUS = 6_371_008.8

        /** The first of [places] a position may be in, or null. */
        fun covering(places: List<PrivatePlace>, lat: Double, lon: Double, accuracy: Double?): PrivatePlace? =
            places.firstOrNull { it.mayContain(lat, lon, accuracy) }

        /** A place drawn by its corners: centred on them, its radius reaching the farthest. */
        fun ofOutline(id: Long, name: String, corners: List<LatLon>): PrivatePlace {
            require(corners.size >= 3) { "an outline needs three corners" }
            val lat = corners.sumOf { it.lat } / corners.size
            val lon = corners.sumOf { it.lon } / corners.size
            val radius = kotlin.math.ceil(corners.maxOf { metres(lat, lon, it.lat, it.lon) }).toInt()
            return PrivatePlace(id, name, lat, lon, radius, corners)
        }

        /** Corners as stored: "lat,lon;lat,lon;…". */
        fun encode(corners: List<LatLon>?): String? =
            corners?.takeIf { it.isNotEmpty() }?.joinToString(";") { String.format(Locale.ROOT, "%.7f,%.7f", it.lat, it.lon) }

        /** Corners from [encode]; null when there are none or the text is damaged. */
        fun decode(text: String?): List<LatLon>? {
            if (text.isNullOrBlank()) return null
            return text.split(';').map { pair ->
                val parts = pair.split(',')
                if (parts.size != 2) return null
                LatLon(parts[0].trim().toDoubleOrNull() ?: return null, parts[1].trim().toDoubleOrNull() ?: return null)
            }
        }

        private fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * EARTH_RADIUS * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }

        /** Even-odd rule: a point is inside if a line from it crosses the edges an odd number of times. */
        private fun inside(corners: List<LatLon>, lat: Double, lon: Double): Boolean {
            var inside = false
            var j = corners.lastIndex
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[j]
                if ((a.lat > lat) != (b.lat > lat) && lon < (b.lon - a.lon) * (lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
                j = i
            }
            return inside
        }

        /** Metres from a point to the nearest edge (flat over a place's few kilometres). */
        private fun distanceToEdge(corners: List<LatLon>, lat: Double, lon: Double): Double {
            val perLat = Math.toRadians(1.0) * EARTH_RADIUS
            val perLon = perLat * cos(Math.toRadians(lat))
            fun x(p: LatLon) = (p.lon - lon) * perLon
            fun y(p: LatLon) = (p.lat - lat) * perLat
            var nearest = Double.MAX_VALUE
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                val ax = x(a); val ay = y(a); val bx = x(b); val by = y(b)
                val dx = bx - ax; val dy = by - ay
                val length = dx * dx + dy * dy
                // the point (0, 0) projected on the edge, kept between its ends
                val t = if (length == 0.0) 0.0 else ((-ax * dx - ay * dy) / length).coerceIn(0.0, 1.0)
                nearest = minOf(nearest, hypot(ax + t * dx, ay + t * dy))
            }
            return nearest
        }
    }
}
