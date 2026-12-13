package net.eneiluj.nextcloud.phonetrack.android.map

import kotlin.math.abs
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
 * The history is everything from the time filter's start ([windowStart]), or everything (All).
 * It comes a page at a time, newest first; [nextStep] says whether to go on. Once it's in
 * ([historyLoaded]), later requests ask only for newer points.
 */
class MapData(windowStart: Long? = null) {

    private val tracks = HashMap<String, TreeMap<Long, BasicLocation>>()
    private val colors = HashMap<String, String?>()

    /** The newest point the server has sent; the next request asks only for later ones. */
    private var newestFromServer: Long? = null

    /** The time filter's start (seconds), or null for All. */
    var windowStart: Long? = windowStart
        private set

    /** The history for the current filter has been fetched; until then [historyLoaded] is false. */
    var historyLoaded = false
        private set

    /** How many of each device's newest points have been asked for: where the history's next page starts. */
    var historyOffset = 0
        private set

    /** The user wants the history past [ASK_AT] points. */
    var keepGoing = false

    /** Goes up each time everything is forgotten. */
    var generation = 0
        private set

    /** The oldest point of each full device in the last page of history. */
    private var pageOldest = emptyMap<String, Long>()

    /** The newest point read of each of the phone's jobs, by id. */
    private val newestLocal = HashMap<Long, Long>()

    /** How many points there are, of all devices. */
    val size: Int get() = tracks.values.sumOf { it.size }

    /** What to ask the server for once the history is in: only what it hasn't sent yet. */
    val nextTsmin: Long? get() = catchUpFrom ?: newestFromServer?.plus(1) ?: windowStart

    /** Set while fetching new points a page at a time: if a page fails, the next try starts here. */
    var catchUpFrom: Long? = null

    /** How far back (seconds) the history has come so far, or null before the first page. */
    val historyBackTo: Long? get() = pageOldest.values.minOrNull()

    val deviceNames: Set<String> get() = tracks.keys

    /** Adds points of this phone's job for [device]; true when anything is new. */
    fun addLocal(jobId: Long, device: String, points: List<BasicLocation>): Boolean {
        points.maxOfOrNull { it.timestamp }?.let { newestLocal[jobId] = it }
        return add(device, points)
    }

    /** From when (seconds) to read the points of one of the phone's jobs. */
    fun localSince(jobId: Long): Long = newestLocal[jobId] ?: windowStart ?: Long.MIN_VALUE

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

    /** What to do about the history's next page. */
    fun nextStep(): HistoryStep = when {
        historyOffset == 0 -> HistoryStep.FETCH
        size >= MAX_POINTS -> HistoryStep.FULL
        size >= ASK_AT && !keepGoing -> HistoryStep.ASK
        else -> HistoryStep.FETCH
    }

    /**
     * Takes note of a page of history. [Page.MORE] if any device's page was full, so there may be
     * older points; [Page.REPEATED] if the full ones go back no further than the last page did, so
     * asking for more would go on forever.
     */
    fun pageLoaded(page: Map<String, List<BasicLocation>>): Page {
        historyOffset += PAGE
        val full = page.filterValues { it.size >= PAGE }.mapValues { (_, points) -> points.minOf { it.timestamp } }
        val older = full.any { (device, oldest) -> oldest < (pageOldest[device] ?: Long.MAX_VALUE) }
        pageOldest = full
        return when {
            full.isEmpty() -> Page.LAST
            older -> Page.MORE
            else -> Page.REPEATED
        }
    }

    enum class Page { MORE, LAST, REPEATED }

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

    /** Forgets everything, for a different view of the map. */
    fun reset() = forget()

    private fun forget() {
        tracks.clear()
        newestLocal.clear()
        newestFromServer = null
        catchUpFrom = null
        historyLoaded = false
        historyOffset = 0
        pageOldest = emptyMap()
        keepGoing = false
        generation++
    }

    private fun add(device: String, points: List<BasicLocation>): Boolean {
        if (points.isEmpty()) return false
        val track = tracks.getOrPut(device) { TreeMap() }
        var changed = false
        for (point in points) {
            if (track.put(point.timestamp, point) == null) changed = true
        }
        trim()
        return changed
    }

    /** Drops the oldest points over [MAX_POINTS]. */
    private fun trim() {
        var over = size - MAX_POINTS
        while (over-- > 0) {
            val oldest = tracks.values.filter { it.isNotEmpty() }.minBy { it.firstKey() }
            oldest.pollFirstEntry()
        }
    }

    companion object {
        /** The most points kept, of all devices: what the phone's memory can be expected to hold. */
        const val MAX_POINTS = 100_000

        /** With this many points and more to come, the user is asked whether to go on. */
        const val ASK_AT = 10_000

        /** Points per device in one request; servers may refuse many more. */
        const val PAGE = 1_000

        /** The most points a device's line is drawn with. */
        const val LINE_POINTS = 5_000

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

        /**
         * [points] thinned to [max] that keep the line's shape ("largest triangle three buckets"):
         * the ends, and of each stretch between, the point that sticks out the most.
         */
        fun thin(points: List<BasicLocation>, max: Int = LINE_POINTS): List<BasicLocation> {
            if (points.size <= max || max < 3) return points
            val stretch = (points.size - 2).toDouble() / (max - 2)
            val result = ArrayList<BasicLocation>(max)
            result += points[0]
            for (bucket in 0 until max - 2) {
                val from = 1 + (bucket * stretch).toInt()
                val to = 1 + ((bucket + 1) * stretch).toInt()
                // the middle of the next stretch, or the last point
                val nextTo = minOf(1 + ((bucket + 2) * stretch).toInt(), points.size)
                var lat = 0.0
                var lon = 0.0
                for (i in to until nextTo) {
                    lat += points[i].lat
                    lon += points[i].lon
                }
                lat /= nextTo - to
                lon /= nextTo - to
                val last = result.last()
                var best = points[from]
                var bestArea = -1.0
                for (i in from until to) {
                    val p = points[i]
                    val area = abs((last.lon - lon) * (p.lat - last.lat) - (last.lon - p.lon) * (lat - last.lat))
                    if (area > bestArea) {
                        bestArea = area
                        best = p
                    }
                }
                result += best
            }
            result += points.last()
            return result
        }

        /** The points drawn as a line: those of the last [lastMinutes] (0 = all). */
        fun recent(points: List<BasicLocation>, lastMinutes: Int, nowSeconds: Long): List<BasicLocation> {
            if (lastMinutes <= 0) return points
            val since = nowSeconds - 60L * lastMinutes
            return points.filter { it.timestamp >= since }
        }
    }
}

/** What to do about the next page of history: fetch it, ask the user first, or stop as it's full. */
enum class HistoryStep { FETCH, ASK, FULL }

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
