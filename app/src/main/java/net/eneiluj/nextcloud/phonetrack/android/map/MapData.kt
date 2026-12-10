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
 *
 * What the history is depends on the time filter: with none (All), each device's newest [limit]
 * points; with one, every point since [windowStart], up to [WINDOW_CAP] per device. Once the
 * history is in ([historyLoaded]), later requests ask only for newer points.
 */
class MapData(limit: Int, windowStart: Long? = null) {

    private val tracks = HashMap<String, TreeMap<Long, BasicLocation>>()
    private val colors = HashMap<String, String?>()

    /** The newest point the server has sent; the next request asks only for later ones. */
    private var newestFromServer: Long? = null

    /** How many points each device keeps with no time filter, the newest ones. */
    var limit: Int = limit
        private set

    /** The time filter's start (seconds), or null for All. */
    var windowStart: Long? = windowStart
        private set

    /** The history for the current filter has been fetched; until then [historyLoaded] is false. */
    var historyLoaded = false
        private set

    /** How many points each device keeps: [limit] for All, [WINDOW_CAP] with a time filter. */
    val keep: Int get() = if (windowStart == null) limit else WINDOW_CAP

    /** What to ask the server for once the history is in: only what it hasn't sent yet. */
    val nextTsmin: Long? get() = newestFromServer?.plus(1) ?: windowStart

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

    /** The whole history for the current filter has arrived. */
    fun markHistoryLoaded() {
        historyLoaded = true
    }

    /** Points of [device], oldest first. */
    fun points(device: String): List<BasicLocation> = tracks[device]?.values?.toList().orEmpty()

    fun color(device: String): String? = colors[device]

    /** The server now has [color] for [device]. */
    fun setColor(device: String, color: String) {
        colors[device] = color
    }

    /**
     * Changes how many points are kept with no time filter. A higher limit forgets everything,
     * so the history is fetched again; a lower one only drops the oldest points. Returns true
     * when the history has to be fetched again.
     */
    fun changeLimit(newLimit: Int): Boolean {
        val refetch = windowStart == null && newLimit > limit
        limit = newLimit
        if (refetch) forget() else tracks.values.forEach { trim(it) }
        return refetch
    }

    /**
     * Changes the time filter's start (null: All). A filter going back further than what was
     * fetched, or a change between All and a time filter, forgets everything, so the history is
     * fetched again. A shorter filter keeps what's there, and [windowStart] stays where the
     * fetched history starts. Returns true when the history has to be fetched again.
     */
    fun changeWindow(newStart: Long?): Boolean {
        val old = windowStart
        val refetch = if (old == null || newStart == null) (old == null) != (newStart == null) else newStart < old
        if (refetch) {
            windowStart = newStart
            forget()
        }
        return refetch
    }

    private fun forget() {
        tracks.clear()
        newestFromServer = null
        historyLoaded = false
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
        while (track.size > keep) track.pollFirstEntry()
    }

    companion object {
        /** The most points per device fetched for a time filter. */
        const val WINDOW_CAP = 10_000

        /** Points per request when fetching a time filter's history. */
        const val PAGE = 1_000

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
