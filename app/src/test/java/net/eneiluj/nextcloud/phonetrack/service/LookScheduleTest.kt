package net.eneiluj.nextcloud.phonetrack.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jobs that find a position the moment they look; times in seconds. */
class LookScheduleTest {

    private class TestJob(
        seconds: Int, dueAt: Int? = 0, override val setsBeat: Boolean = true, override val looksAlways: Boolean = false,
    ) : LookSchedule.Job {
        override val intervalMillis = seconds * 1000L
        override var due: Long? = dueAt?.let { it * 1000L }
        override var lookingSince: Long? = null
        val looks = mutableListOf<Int>()
    }

    /** Runs the alarm until [end], each ringing [late] seconds after it was asked for. */
    private fun run(vararg jobs: TestJob, end: Int, late: Int = 0): List<Int> {
        val schedule = LookSchedule()
        val wakes = mutableListOf<Int>()
        var now = 0L
        while (true) {
            now = maxOf(now, schedule.nextWake(jobs.toList(), now) ?: break) + late * 1000L
            if (now > end * 1000L) break
            val looks = schedule.ready(jobs.toList(), now)
            assertTrue("woke for nothing at $now", looks.isNotEmpty())
            wakes += (now / 1000).toInt()
            for ((job, from) in looks) {
                job.looks += (now / 1000).toInt()
                job.due = from + job.intervalMillis
            }
        }
        return wakes
    }

    @Test
    fun slowerJobsLookOnTheBeatNearestToWhenTheyAreDue() {
        val fastest = TestJob(60)
        val five = TestJob(300)
        val ninety = TestJob(90)
        val seventy = TestJob(70)
        val wakes = run(five, ninety, fastest, seventy, end = 900)
        assertEquals((0..900 step 60).toList(), wakes)
        assertEquals(wakes, fastest.looks)
        assertEquals(listOf(0, 300, 600, 900), five.looks)
        assertEquals(listOf(0, 120, 180, 300, 360), ninety.looks.take(5))
        assertEquals(listOf(0, 60, 120, 240, 300), seventy.looks.take(5))
    }

    @Test
    fun noJobDriftsFromItsOwnSchedule() {
        val fastest = TestJob(60)
        val others = (61..400 step 13).map { TestJob(it) }
        val end = 100_000
        run(fastest, *others.toTypedArray(), end = end)
        for (job in others) {
            val interval = (job.intervalMillis / 1000).toInt()
            job.looks.forEachIndexed { n, at -> assertTrue("$interval s job, look $n at $at", at - n * interval in -30..30) }
        }
    }

    @Test
    fun aloneAJobCountsItsIntervalFromWhenItReallyLooked() {
        val job = TestJob(60)
        run(job, end = 200, late = 5)
        assertEquals(listOf(5, 70, 135, 200), job.looks)
    }

    @Test
    fun withLateAlarmsJobsWithTheSameIntervalStayTogether() {
        val first = TestJob(60)
        val second = TestJob(60, dueAt = 12)
        val wakes = run(first, second, end = 10_000, late = 3)
        assertEquals(first.looks, second.looks)
        assertEquals(wakes, first.looks)
    }

    @Test
    fun aFasterJobWaitingForMotionDoesNotWaitForTheBeat() {
        val schedule = LookSchedule()
        val motion = TestJob(10, dueAt = 20, setsBeat = false)
        val beat = TestJob(60, dueAt = 60)
        assertEquals(20_000L, schedule.nextWake(listOf(motion, beat), 15_000))
        assertEquals(listOf(motion), schedule.ready(listOf(motion, beat), 20_000).map { it.job })
    }

    @Test
    fun withNothingDueThereIsNoAlarm() {
        assertNull(LookSchedule().nextWake(listOf(TestJob(60, dueAt = null, setsBeat = false)), 0))
    }
}
