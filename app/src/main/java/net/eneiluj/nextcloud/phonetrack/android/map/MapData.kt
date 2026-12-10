package net.eneiluj.nextcloud.phonetrack.android.map

import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import java.util.TreeMap

/**
 * The points of a session's devices, from the server and from this phone's own jobs.
 *
 * Points are kept by time, one per second per device, so the same point from both places is
 * kept once. The old map stopped asking the server for anything older than the phone's newest
 * point, which hid the whole history: the server's position here only moves with what the
 * server itself sent.
 */
class MapData(limit: Int) {

    private val tracks = HashMap<String, TreeMap<Long, BasicLocation>>()
    private val colors = HashMap<String, String?>()

    /** The newest point the server has sent; the next request asks only for later ones. */
    private var newestFromServer: Long? = null

    /** How many points each device keeps, the newest ones. */
    var limit: Int = limit
        private set

    /** What to ask the server for: only what it hasn't sent yet, or everything when null. */
    val nextTsmin: Long? get() = newestFromServer?.plus(1)

    val deviceNames: Set<String> get() = tracks.keys

    /** Adds points of this phone's job for [device]; true when anything is new. */
    fun addLocal(device: String, points: List<BasicLocation>): Boolean = add(device, points)

    /** Adds a server reply; true when anything is new (points or a colour). */
    fun addServer(locations: Map<String, List<BasicLocation>>, colors: Map<String, String?>): Boolean {
        var changed = false
        for ((device, points) in locations) {
            if (add(device, points)) changed = true
            points.maxOfOrNull { it.timestamp }?.let { newest ->
                newestFromServer = maxOf(newestFromServer ?: newest, newest)
            }
        }
        for ((device, color) in colors) {
            if (device in tracks && color != null && this.colors[device] != color) {
                this.colors[device] = color
                changed = true
            }
        }
        return changed
    }

    /** Points of [device], oldest first. */
    fun points(device: String): List<BasicLocation> = tracks[device]?.values?.toList().orEmpty()

    fun color(device: String): String? = colors[device]

    /**
     * Changes how many points are kept. A higher limit forgets everything, so the next request
     * fetches the history again; a lower one only drops the oldest points.
     */
    fun changeLimit(newLimit: Int) {
        if (newLimit > limit) {
            tracks.clear()
            newestFromServer = null
        }
        limit = newLimit
        tracks.values.forEach { trim(it) }
    }

    private fun add(device: String, points: List<BasicLocation>): Boolean {
        if (points.isEmpty()) return false
        val track = tracks.getOrPut(device) { TreeMap() }
        var changed = false
        for (point in points) {
            if (track.put(point.timestamp, point) == null) changed = true
        }
        trim(track)
        return changed
    }

    private fun trim(track: TreeMap<Long, BasicLocation>) {
        while (track.size > limit) track.pollFirstEntry()
    }

    companion object {
        /** Colours to choose from, and given in turn to devices the server has no colour for. */
        val PALETTE = listOf(
            "#E53935", "#1E88E5", "#43A047", "#FB8C00", "#8E24AA", "#00ACC1",
            "#D81B60", "#3949AB", "#7CB342", "#6D4C41", "#FDD835", "#546E7A",
        )

        /**
         * A colour for each device, in [names] order: the one chosen on this phone, else the
         * server's, else the next palette colour, so devices without one still differ.
         */
        fun colors(names: List<String>, chosen: (String) -> String?, server: (String) -> String?): Map<String, String> {
            var next = 0
            return names.associateWith { name -> chosen(name) ?: server(name) ?: PALETTE[next++ % PALETTE.size] }
        }

        /** The points drawn as a line: those of the last [lastMinutes] (0 = all). */
        fun recent(points: List<BasicLocation>, lastMinutes: Int, nowSeconds: Long): List<BasicLocation> {
            if (lastMinutes <= 0) return points
            val since = nowSeconds - 60L * lastMinutes
            return points.filter { it.timestamp >= since }
        }
    }
}

/** The map buttons that stay on or off, saved between visits. */
data class MapOptions(
    val myPosition: Boolean = true,
    val followMe: Boolean = false,
    val autoZoom: Boolean = true,
    val rotation: Boolean = false,
    val layer: String = DEFAULT_LAYER,
) {
    /** Hiding my position also stops following it. */
    fun toggleMyPosition() = if (myPosition) copy(myPosition = false, followMe = false) else copy(myPosition = true)

    /** Following my position shows it and turns automatic zoom off, as the two would fight. */
    fun toggleFollowMe() = if (followMe) copy(followMe = false) else copy(followMe = true, myPosition = true, autoZoom = false)

    /** Automatic zoom stops following my position. */
    fun toggleAutoZoom() = if (autoZoom) copy(autoZoom = false) else copy(autoZoom = true, followMe = false)

    fun toggleRotation() = copy(rotation = !rotation)

    /** Fixes saved combinations the buttons can't make, in the old map's order. */
    fun consistent() = when {
        !myPosition && followMe -> copy(followMe = false)
        followMe && autoZoom -> copy(autoZoom = false)
        else -> this
    }

    companion object {
        const val DEFAULT_LAYER = "OpenStreetMap Mapnik"
    }
}
