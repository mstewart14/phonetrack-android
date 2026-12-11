package net.eneiluj.nextcloud.phonetrack.util

import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import java.io.Writer
import java.time.Instant
import java.util.Locale

/** How much of a job to export. */
enum class GpxRange {
    /** Since the job was last switched on. */
    RUN,
    DAY,
    WEEK,
    /** Everything still on the phone. */
    ALL;

    /** The positions of [points] (oldest first) in this range, at [now] (seconds). */
    fun select(points: List<DBLogjobLocation>, now: Long): List<DBLogjobLocation> = when (this) {
        RUN -> points.filter { it.isCurrentRun }
        DAY -> points.filter { it.timestamp >= now - 24 * 3600 }
        WEEK -> points.filter { it.timestamp >= now - 7 * 24 * 3600 }
        ALL -> points
    }
}

/** Writes positions as a GPX 1.1 track, without a library. */
object Gpx {

    /** Writes [points] (oldest first, times in seconds) as one track called [name]. */
    fun write(out: Writer, name: String, points: List<BasicLocation>) {
        val title = escape(name)
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write("<gpx version=\"1.1\" creator=\"PhoneTrack\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        out.write("  <metadata>\n    <name>$title</name>\n")
        points.firstOrNull()?.let { out.write("    <time>${time(it.timestamp)}</time>\n") }
        out.write("  </metadata>\n")
        out.write("  <trk>\n    <name>$title</name>\n    <trkseg>\n")
        for (p in points) {
            // the schema's order: ele, time, then sat
            out.write("      <trkpt lat=\"${number(p.lat)}\" lon=\"${number(p.lon)}\">")
            p.altitude?.takeIf { it.isFinite() }?.let { out.write("<ele>${number(it)}</ele>") }
            out.write("<time>${time(p.timestamp)}</time>")
            p.satellites?.takeIf { it >= 0 }?.let { out.write("<sat>$it</sat>") }
            out.write("</trkpt>\n")
        }
        out.write("    </trkseg>\n  </trk>\n</gpx>\n")
    }

    /** A file name from a job title: no characters file systems refuse, ending in .gpx. */
    fun fileName(title: String): String {
        val base = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(100)
        return (base.ifEmpty { "PhoneTrack" }) + ".gpx"
    }

    private fun time(seconds: Long) = Instant.ofEpochSecond(seconds).toString()

    // a dot as decimal separator whatever the phone's language; no exponent
    private fun number(value: Double) = String.format(Locale.ROOT, "%.7f", value).trimEnd('0').trimEnd('.')

    private fun escape(text: String) = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                // characters XML 1.0 doesn't allow
                in '\u0000'..'\u0008', '\u000B', '\u000C', in '\u000E'..'\u001F' -> {}
                else -> append(c)
            }
        }
    }
}
