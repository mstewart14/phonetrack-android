package net.eneiluj.nextcloud.phonetrack.util

import android.location.Location

/**
 * A location whose fix time is corrected for receivers that get the GPS week-number
 * rollover wrong (1024 weeks early).
 */
class CorrectingLocation(location: Location) : Location(location) {

    // The Java version compared milliseconds with seconds, so it never corrected anything.
    private val corrected: Long = location.time.let { time ->
        if (time < System.currentTimeMillis() - ROLLOVER_CYCLE_MILLIS / 2) time + ROLLOVER_CYCLE_MILLIS else time
    }

    override fun getTime(): Long = corrected

    private companion object {
        const val ROLLOVER_CYCLE_MILLIS = 1024L * 7 * 24 * 60 * 60 * 1000
    }
}
