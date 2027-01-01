package net.eneiluj.nextcloud.phonetrack.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JumpFilterTest {

    private val limits = JumpFilter.Limits(maxSpeed = 70.0, maxAcceleration = 4.0)
    private val filter = JumpFilter()

    /** A position [metres] north of the start. */
    private fun jump(metres: Double, seconds: Double, speed: Double? = null, accuracy: Double = 5.0, limits: JumpFilter.Limits = this.limits) =
        filter.isJump(JumpFilter.Fix(49.0 + metres / 111_195.0, -123.0, accuracy, seconds, speed), limits)

    @Test
    fun aJumpIsLeftOutAndTheTrackCarriesOnFromBeforeIt() {
        assertFalse(jump(0.0, 0.0))
        assertTrue(jump(50_000.0, 60.0))
        assertFalse(jump(1200.0, 120.0))
    }

    @Test
    fun theThirdInARowIsTaken() {
        assertFalse(jump(50_000.0, 0.0))
        assertTrue(jump(0.0, 1.0))
        assertTrue(jump(1.0, 2.0))
        assertFalse(jump(2.0, 3.0))
        // and is the one to compare with now
        assertFalse(jump(3.0, 4.0))
        assertTrue(jump(50_000.0, 5.0))
    }

    @Test
    fun jumpsMustBeInARow() {
        assertFalse(jump(0.0, 0.0))
        repeat(4) { n ->
            assertTrue(jump(50_000.0, n * 10 + 1.0))
            assertTrue(jump(50_000.0, n * 10 + 2.0))
            assertFalse(jump(0.0, n * 10 + 5.0))
        }
    }

    @Test
    fun speedLimit() {
        assertFalse(jump(0.0, 0.0))
        // 71 m/s is too fast, 69 is not
        assertTrue(jump(71 * 100 + 15.0, 100.0))
        assertFalse(jump(69 * 100 + 15.0, 100.0))
        // a train at 300 km/h needs a higher limit
        val fast = JumpFilter.Limits(maxSpeed = 100.0, maxAcceleration = 4.0)
        assertFalse(jump(69 * 100 + 83.3 * 100, 200.0, limits = fast))
    }

    @Test
    fun nothingGoesFrom0To40MetresPerSecondIn2Seconds() {
        assertFalse(jump(0.0, 0.0, speed = 0.0))
        assertTrue(jump(80.0 + 15, 2.0))
        // the same distance in a time a car could do it in
        assertFalse(jump(80.0 + 15, 6.0))
    }

    @Test
    fun loggingThatStartsAtSpeedLosesNothing() {
        // 110 km/h, a position each second, with or without a speed from GPS
        for (reported in listOf(30.5, null)) {
            val filter = JumpFilter()
            for (s in 0..60) {
                val fix = JumpFilter.Fix(49.0 + s * 30.5 / 111_195.0, -123.0, 4.0, s.toDouble(), reported)
                assertFalse("$s s, speed $reported", filter.isJump(fix, limits))
            }
        }
    }

    @Test
    fun aDriveCarriesOnAfterTheThirdJumpIsTaken() {
        assertFalse(jump(50_000.0, 0.0))
        val left = (1..60).count { jump(it * 30.5, it.toDouble()) }
        assertEquals(2, left)
    }

    @Test
    fun aFlightIsNoJumpWhenGpsMeasuredItsSpeed() {
        // 120 m/s is over the limit, but GPS measured it as well
        assertFalse(jump(0.0, 0.0, speed = 118.0))
        assertFalse(jump(120 * 100.0, 100.0, speed = 121.0))
        // coming down: about 100 m/s on the way, 80 at the end
        assertFalse(jump(120 * 100 + 100 * 100.0, 200.0, speed = 80.0))
        // too far for either speed
        assertTrue(jump(120 * 100 + 100 * 100 + 130 * 100.0, 300.0, speed = 80.0))
    }

    @Test
    fun withoutAMeasuredSpeedTheLimitStands() {
        assertFalse(jump(0.0, 0.0))
        assertTrue(jump(120 * 100.0, 100.0))
        // a speed worked out from positions doesn't raise it
        assertFalse(jump(69 * 200.0, 200.0))
        assertTrue(jump(69 * 200 + 80 * 100.0, 300.0))
    }

    @Test
    fun aJumpWithAnOrdinarySpeedIsStillAJump() {
        assertFalse(jump(0.0, 0.0, speed = 28.0))
        assertTrue(jump(3000.0, 30.0, speed = 28.0))
    }

    @Test
    fun hardBrakingIsNoJump() {
        assertFalse(jump(0.0, 0.0, speed = 40.0))
        assertFalse(jump(30.0, 1.0, speed = 20.0))
        assertFalse(jump(35.0, 2.0, speed = 0.0))
    }

    @Test
    fun aMoveWithinTheAccuracyIsNoJump() {
        assertFalse(jump(0.0, 0.0, accuracy = 60.0))
        assertFalse(jump(100.0, 1.0, accuracy = 50.0))
    }

    @Test
    fun aPositionOlderThanTheLastIsNotJudged() {
        assertFalse(jump(0.0, 10.0))
        assertFalse(jump(50_000.0, 10.0))
        assertFalse(jump(50_000.0, 5.0))
        // nor compared with
        assertFalse(jump(10.0, 20.0))
    }
}
