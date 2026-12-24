package net.eneiluj.nextcloud.phonetrack.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JumpLimitsTest {

    @Test
    fun theLimitsAreWholeNumbersInRange() {
        assertEquals(252, JumpLimits.parse("252", JumpLimits.KMH_RANGE))
        for (bad in listOf(null, "", "19", "5001", "-30", "+30", "99.5", "fast", "99999999999")) assertNull(bad, JumpLimits.parse(bad, JumpLimits.KMH_RANGE))
        assertNull(JumpLimits.parse("0", JumpLimits.ACCELERATION_RANGE))
    }
}
