package net.eneiluj.nextcloud.phonetrack.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A place kept out of the history, such as home or work: a job that leaves private places out
 * neither stores nor sends a position that may be within [radius] metres of the centre.
 */
data class PrivatePlace(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    /** In metres. */
    val radius: Int,
) {
    /** Metres from the centre to a point. */
    fun distanceTo(lat: Double, lon: Double): Double {
        val dLat = Math.toRadians(lat - this.lat)
        val dLon = Math.toRadians(lon - this.lon)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(this.lat)) * cos(Math.toRadians(lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /**
     * True if a position [accuracy] metres either way could be inside: a fuzzy position near the
     * edge counts as inside, so the place stays private.
     */
    fun mayContain(lat: Double, lon: Double, accuracy: Double?): Boolean =
        distanceTo(lat, lon) - (accuracy?.coerceAtLeast(0.0) ?: 0.0) <= radius

    companion object {
        const val DEFAULT_RADIUS = 150
        const val MIN_RADIUS = 50
        const val MAX_RADIUS = 2000

        private const val EARTH_RADIUS = 6_371_008.8

        /** The first of [places] a position may be in, or null. */
        fun covering(places: List<PrivatePlace>, lat: Double, lon: Double, accuracy: Double?): PrivatePlace? =
            places.firstOrNull { it.mayContain(lat, lon, accuracy) }
    }
}
