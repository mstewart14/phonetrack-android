package net.eneiluj.nextcloud.phonetrack.service

import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import kotlin.math.max

/**
 * Tells positions the phone can't have reached: too far from the previous one for the time that
 * passed, or needing an acceleration no vehicle has. After two jumps in a row, a third position
 * that still disagrees is taken: the previous one was the bad one.
 *
 * The rules follow TrackFilter in PhoneTrack Go (GPL-3.0), https://github.com/amarok-dx/phonetrack-go
 */
class JumpFilter {

    /** The fastest believable move, in m/s, and the hardest acceleration, in m/s². */
    data class Limits(val maxSpeed: Double, val maxAcceleration: Double)

    /** [seconds] is on any clock that never goes back; [speed] is what GPS measured, in m/s, if it did. */
    data class Fix(val lat: Double, val lon: Double, val accuracy: Double, val seconds: Double, val speed: Double?)

    private var previous: Fix? = null
    /** The speed at [previous] in m/s, null when it isn't known. */
    private var previousSpeed: Double? = null
    private var jumps = 0

    /** Whether [fix] should be left out. If not, the next one is compared with it. */
    fun isJump(fix: Fix, limits: Limits): Boolean {
        val from = previous ?: return take(fix, fix.speed)
        val elapsed = fix.seconds - from.seconds
        // no newer than the previous one (a network position that waited): no speed to work out
        if (elapsed <= 0) return false
        val distance = SupportUtil.distance(from.lat, fix.lat, from.lon, fix.lon, null, null)
        // both positions are only so accurate: the shortest move that explains them
        val moved = distance - max(MIN_MOVE, from.accuracy + fix.accuracy)
        val speed = moved / elapsed
        val before = previousSpeed
        val jump = speed > limits.maxSpeed ||
            (speed > ACCELERATION_FROM && before != null && (speed - before) / elapsed > limits.maxAcceleration)
        if (jump && ++jumps < TAKEN_AFTER) return true
        // the way here says nothing about the speed if the previous position was wrong
        return take(fix, fix.speed ?: if (jump) null else distance / elapsed)
    }

    private fun take(fix: Fix, speed: Double?): Boolean {
        previous = fix
        previousSpeed = speed
        jumps = 0
        return false
    }

    companion object {
        /** The third position in a row that looks like a jump is taken. */
        private const val TAKEN_AFTER = 3
        /** Shorter moves, in metres, are never jumps. */
        private const val MIN_MOVE = 15.0
        /** Accelerations only count above this speed, in m/s. */
        private const val ACCELERATION_FROM = 15.0
    }
}
