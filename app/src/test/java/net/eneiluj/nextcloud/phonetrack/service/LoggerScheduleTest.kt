package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/**
 * When each kind of job looks for positions and which it keeps, second by second on a simulated
 * clock. Only what shows from outside is checked: when GPS is on, and what's stored.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [LoggerScheduleTest.MotionSensors::class])
class LoggerScheduleTest {

    /** Robolectric has no trigger sensors: keeps who waits for motion. */
    @Implements(SensorManager::class)
    class MotionSensors : ShadowSensorManager() {
        @Implementation
        fun requestTriggerSensor(listener: TriggerEventListener, sensor: Sensor): Boolean = waiting.add(listener)

        @Implementation
        fun cancelTriggerSensor(listener: TriggerEventListener, sensor: Sensor?): Boolean = waiting.remove(listener)

        companion object {
            val waiting = CopyOnWriteArraySet<TriggerEventListener>()
        }
    }

    private class Seen(val lat: Double = 49.1, val accuracy: Float = 5f)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val locations = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val jobs = mutableListOf<Long>()
    private val places = mutableListOf<Long>()
    private var service: ServiceController<LoggerService>? = null

    /** Seconds since the service started. */
    private var now = 0
    /** What GPS and the network find in a given second while asked, null for nothing. */
    private var gps: (Int) -> Seen? = { Seen() }
    private var network: (Int) -> Seen? = { null }
    /** The seconds in which the phone starts moving. */
    private var motionAt = setOf<Int>()

    /** The seconds GPS was asked for positions in. */
    private val gpsOn = mutableListOf<Int>()
    /** The seconds each job stored a position in. */
    private val kept = mutableMapOf<Long, MutableList<Int>>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(app.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
            .addSensor(ShadowSensor.newInstance(Sensor.TYPE_SIGNIFICANT_MOTION))
        MotionSensors.waiting.clear()
    }

    @After
    fun cleanUp() {
        service?.let {
            val thread = loggingThread()?.thread
            it.destroy()
            thread?.join(5000)
        }
        jobs.forEach(db::deleteLogjob)
        places.forEach(db::deletePlace)
        prefs.edit {
            remove("locationProviders")
            remove("jumpFilter")
        }
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsDeviceIdleMode(false)
    }

    private fun addJob(
        interval: Int = 60, timeout: Int = 30, distance: Int = 0, accuracy: Int = 50,
        gpsKeptOn: Boolean = false, motion: Boolean = false, mixed: Boolean = false,
    ): Long = db.addLogjob(
        DBLogjob(
            0, "Schedule test", "https://track.example/l", "", "",
            minTime = interval, minDistance = distance, minAccuracy = accuracy,
            keepGpsOnBetweenFixes = gpsKeptOn, useSignificantMotion = motion, useSignificantMotionMixed = mixed,
            locationRequestTimeout = timeout, post = false, isEnabled = true, nbSync = 0, login = null, password = null, json = false,
        ),
    ).also { jobs += it }

    /** Waits until the logging and main threads have nothing left to do at this time. */
    private fun settle() {
        repeat(3) {
            loggingThread()?.let { shadowOf(it).idle() }
            ShadowLooper.idleMainLooper()
        }
    }

    private fun loggingThread() = service?.get()?.let { logger ->
        val handler = LoggerService::class.java.getDeclaredField("handler").apply { isAccessible = true }.get(logger) as Handler
        handler.looper.takeIf { it.thread.isAlive }
    }

    private fun gpsIsOn() = shadowOf(locations).getLocationRequests(LocationManager.GPS_PROVIDER).isNotEmpty()
    private fun networkIsOn() = shadowOf(locations).getLocationRequests(LocationManager.NETWORK_PROVIDER).isNotEmpty()

    private fun find(provider: String, seen: Seen) = shadowOf(locations).simulateLocation(
        Location(provider).apply {
            latitude = seen.lat
            longitude = -123.1
            accuracy = seen.accuracy
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        },
    )

    /** Rings the alarms that are due, and hands the service what they (or anything else) start. */
    private fun deliver() {
        for (alarm in shadowOf(alarms).scheduledAlarms.filter { it.triggerAtMs <= SystemClock.elapsedRealtime() }) {
            shadowOf(alarms).fireAlarm(alarm)
        }
        ShadowLooper.idleMainLooper()
        while (true) {
            val intent = shadowOf(app).nextStartedService ?: break
            if (intent.component?.className == LoggerService::class.java.name) command(intent)
        }
        settle()
    }

    private var startId = 1
    private fun command(intent: Intent) {
        service!!.withIntent(intent).startCommand(0, ++startId)
        settle()
    }

    /** What the job list does after a job is added, changed, enabled or disabled. */
    private fun jobChanged(job: Long) = command(
        Intent(app, LoggerService::class.java)
            .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
            .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, job),
    )

    /** Starts the service if it isn't on, and lets time pass up to and including second [end]. */
    private fun runTo(end: Int) {
        if (service == null) {
            service = Robolectric.buildService(LoggerService::class.java).create().startCommand(0, 1)
            settle()
            assertTrue(LoggerService.isRunning())
        }
        while (now <= end) {
            deliver()
            if (now in motionAt) {
                // a trigger sensor fires once, then has to be asked again
                val listeners = MotionSensors.waiting.toList()
                MotionSensors.waiting.removeAll(listeners.toSet())
                listeners.forEach { it.onTrigger(null) }
                settle()
            }
            if (gpsIsOn()) gpsOn += now
            if (networkIsOn()) network(now)?.let { find(LocationManager.NETWORK_PROVIDER, it) }
            settle()
            if (gpsIsOn()) gps(now)?.let { find(LocationManager.GPS_PROVIDER, it) }
            settle()
            for (job in jobs) {
                val seconds = kept.getOrPut(job) { mutableListOf() }
                while (seconds.size < db.getLocationsOfLogjob(job).size) seconds += now
            }
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
            now++
        }
    }

    // on an interval

    @Test
    fun aJobLooksOncePerIntervalAndTurnsGpsOffInBetween() {
        val job = addJob(interval = 60)
        runTo(200)
        assertEquals(listOf(0, 60, 120, 180), kept[job])
        assertEquals(listOf(0, 60, 120, 180), gpsOn)
    }

    @Test
    fun theTimeSpentLookingCountsTowardsTheInterval() {
        val job = addJob(interval = 60)
        gps = { if (it % 60 >= 10) Seen() else null }
        runTo(140)
        assertEquals(listOf(10, 70, 130), kept[job])
        assertEquals((0..10) + (60..70) + (120..130), gpsOn)
    }

    @Test
    fun withNothingFoundItGivesUpAtTheTimeoutUntilTheNextInterval() {
        val job = addJob(interval = 60, timeout = 30)
        gps = { if (it >= 60) Seen() else null }
        runTo(130)
        assertEquals(listOf(60, 120), kept[job])
        assertEquals((0..29) + 60 + 120, gpsOn)
    }

    @Test
    fun withoutATimeoutItLooksUntilItFinds() {
        val job = addJob(interval = 60, timeout = 0)
        gps = { if (it >= 100) Seen() else null }
        runTo(170)
        // the interval was long over: it looks again right away, once
        assertEquals(100, kept[job]!!.first())
        assertEquals((0..100).toList(), gpsOn.filter { it <= 100 })
    }

    @Test
    fun aPositionThatIsNotAccurateEnoughIsSkippedAndTheSearchGoesOn() {
        val job = addJob(interval = 60, accuracy = 20)
        gps = { Seen(accuracy = if (it % 60 < 5) 100f else 10f) }
        runTo(70)
        assertEquals(listOf(5, 65), kept[job])
        assertEquals((0..5) + (60..65), gpsOn)
    }

    @Test
    fun aPositionTooCloseToTheLastIsSkippedUntilTheTimeout() {
        val job = addJob(interval = 60, timeout = 30, distance = 20)
        // 22 m
        gps = { Seen(lat = if (it < 125) 49.1 else 49.1002) }
        runTo(130)
        assertEquals(listOf(0, 125), kept[job])
        assertEquals(listOf(0) + (60..89) + (120..125), gpsOn)
    }

    @Test
    fun aPositionInAPrivatePlaceIsNotKeptButTheIntervalPassesAsUsual() {
        places += db.savePlace(PrivatePlace(0, "Home", 49.1, -123.1, 150))
        val job = addJob(interval = 60)
        gps = { Seen(lat = if (it < 100) 49.1 else 49.12) }
        runTo(130)
        assertEquals(listOf(120), kept[job])
        assertEquals(listOf(0, 60, 120), gpsOn)
    }

    // impossible jumps

    @Test
    fun aJumpIsLeftOutForEveryJobAndTheSearchGoesOn() {
        val jobs = listOf(addJob(interval = 60), addJob(interval = 60))
        gps = { Seen(lat = if (it == 60) 49.6 else 49.1) }
        runTo(130)
        for (job in jobs) {
            assertEquals(listOf(0, 61, 120), kept[job])
            assertTrue(db.getLocationsOfLogjob(job).all { it.lat == 49.1 })
        }
        assertEquals(listOf(0, 60, 61, 120), gpsOn)
    }

    @Test
    fun aJumpIsKeptWithTheFilterOff() {
        prefs.edit { putBoolean("jumpFilter", false) }
        val job = addJob(interval = 60)
        gps = { Seen(lat = if (it == 60) 49.6 else 49.1) }
        runTo(130)
        assertEquals(listOf(0, 60, 120), kept[job])
    }

    @Test
    fun aPositionThatIsNotAccurateEnoughIsNotWhatTheNextIsComparedWith() {
        val job = addJob(interval = 60, accuracy = 20)
        gps = { if (it == 60) Seen(lat = 49.6, accuracy = 500f) else Seen() }
        runTo(70)
        assertEquals(listOf(0, 61), kept[job])
    }

    @Test
    fun aJobsMinimumDistanceDoesNotHidePositionsFromTheFilter() {
        // 33 km: believable in the ten minutes since the last one kept, not since the last one seen
        val job = addJob(interval = 60, distance = 20_000)
        gps = { Seen(lat = if (it == 600) 49.4 else 49.1) }
        runTo(610)
        assertEquals(listOf(0), kept[job])
    }

    @Test
    fun aNetworkPositionIsCheckedAtTheTimeoutOnceForAllJobs() {
        prefs.edit { putString("locationProviders", "3") }
        shadowOf(locations).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        val jobs = listOf(addJob(interval = 60, timeout = 30), addJob(interval = 60, timeout = 30))
        gps = { if (it == 0) Seen() else null }
        network = { if (it > 0) Seen(lat = 49.6, accuracy = 30f) else null }
        runTo(215)
        // left out at 90 and 150; the third in a row is taken
        for (job in jobs) assertEquals(listOf(0, 210), kept[job])
    }

    // the network

    @Test
    fun aNetworkPositionWaitsForGpsAndIsUsedAtTheTimeout() {
        prefs.edit { putString("locationProviders", "3") }
        shadowOf(locations).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        val job = addJob(interval = 60, timeout = 30)
        network = { Seen(lat = 49.101, accuracy = 30f) }
        gps = { if (it >= 65) Seen() else null }
        runTo(80)
        assertEquals(listOf(30, 65), kept[job])
        assertEquals(setOf(49.101, 49.1), db.getLocationsOfLogjob(job).map { it.lat }.toSet())
        assertEquals((0..29) + (60..65), gpsOn)
    }

    @Test
    fun withOnlyTheNetworkItsPositionsAreUsedRightAway() {
        prefs.edit { putString("locationProviders", "2") }
        shadowOf(locations).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        val job = addJob(interval = 60)
        network = { Seen(accuracy = 30f) }
        runTo(70)
        assertEquals(listOf(0, 60), kept[job])
        assertEquals(emptyList<Int>(), gpsOn)
    }

    // GPS kept on

    @Test
    fun withGpsKeptOnItNeverTurnsOffAndTheIntervalDecidesWhatIsKept() {
        val job = addJob(interval = 10, timeout = 0, gpsKeptOn = true)
        gps = { if (it in 15..24) null else Seen() }
        runTo(50)
        // nothing at 20: the next one found is kept, and the interval runs from there
        assertEquals(listOf(10, 25, 35, 45), kept[job]!!.filter { it >= 10 })
        assertEquals((0..50).toList(), gpsOn)
    }

    // significant motion

    @Test
    fun withoutMotionAMotionJobOnlyTakesItsFirstPosition() {
        val job = addJob(interval = 60, motion = true)
        runTo(300)
        assertEquals(listOf(0), kept[job])
        assertEquals(listOf(0), gpsOn)
    }

    @Test
    fun motionAfterTheIntervalIsLookedAtRightAway() {
        val job = addJob(interval = 60, motion = true)
        motionAt = setOf(90)
        runTo(250)
        assertEquals(listOf(0, 90), kept[job])
        assertEquals(listOf(0, 90), gpsOn)
    }

    @Test
    fun motionDuringTheIntervalWaitsForItsEnd() {
        val job = addJob(interval = 60, motion = true)
        motionAt = setOf(20, 40)
        runTo(250)
        assertEquals(listOf(0, 60), kept[job])
        assertEquals(listOf(0, 60), gpsOn)
    }

    @Test
    fun aMotionJobThatTimesOutWaitsForMotionAgain() {
        val job = addJob(interval = 60, timeout = 30, motion = true)
        gps = { if (it in 90..150) null else Seen() }
        motionAt = setOf(90, 200)
        runTo(250)
        assertEquals(listOf(0, 200), kept[job])
        assertEquals(listOf(0) + (90..119) + 200, gpsOn)
    }

    @Test
    fun aMotionJobThatTimesOutWaitsOutItsInterval() {
        val job = addJob(interval = 60, timeout = 20, motion = true)
        gps = { if (it in 90..150) null else Seen() }
        motionAt = setOf(100, 125)
        runTo(250)
        assertEquals(listOf(0, 160), kept[job])
        assertEquals(listOf(0) + (100..119) + 160, gpsOn)
    }

    @Test
    fun aMotionJobWithoutAnIntervalLooksAtEachMotion() {
        val job = addJob(interval = 0, motion = true)
        motionAt = setOf(5, 7, 100)
        runTo(150)
        assertEquals(listOf(0, 5, 7, 100), kept[job])
        assertEquals(listOf(0, 5, 7, 100), gpsOn)
    }

    @Test
    fun aMixedJobLooksAtTheIntervalAndAtMotionAndMotionRestartsTheInterval() {
        val job = addJob(interval = 60, motion = true, mixed = true)
        motionAt = setOf(80)
        runTo(210)
        assertEquals(listOf(0, 60, 80, 140, 200), kept[job])
        assertEquals(listOf(0, 60, 80, 140, 200), gpsOn)
    }

    // several jobs

    @Test
    fun jobsWithDifferentIntervalsEachGetTheirOwn() {
        val often = addJob(interval = 30, timeout = 20)
        val seldom = addJob(interval = 60)
        runTo(130)
        assertEquals(listOf(0, 30, 60, 90, 120), kept[often])
        assertEquals(listOf(0, 60, 120), kept[seldom])
        assertEquals(listOf(0, 30, 60, 90, 120), gpsOn)
    }

    @Test
    fun jobsStartedApartFallIntoStepAtTheNextLook() {
        val first = addJob(interval = 60)
        runTo(11)
        val second = addJob(interval = 60)
        jobChanged(second)
        runTo(200)
        assertEquals(listOf(0, 60, 120, 180), kept[first])
        assertEquals(listOf(12, 60, 120, 180), kept[second])
        assertEquals(listOf(0, 12, 60, 120, 180), gpsOn)
    }

    @Test
    fun manyJobsTurnGpsOnNoMoreOftenThanTheFastest() {
        val slower = listOf(70, 90, 100, 300).map { addJob(interval = it) }
        val fastest = addJob(interval = 60)
        runTo(610)
        val beat = (0..600 step 60).toList()
        assertEquals(beat, gpsOn)
        assertEquals(beat, kept[fastest])
        assertEquals(listOf(0, 60, 120, 240, 300, 360, 420, 480, 540), kept[slower[0]]!!.filter { it < 600 })
        assertEquals(listOf(0, 120, 180, 300, 360, 480, 540), kept[slower[1]])
        assertEquals(listOf(0, 300, 600), kept[slower[3]])
        // the slower ones keep the very same positions
        val times = db.getLocationsOfLogjob(fastest).map { it.timestamp }.toSet()
        for (job in slower) assertTrue(times.containsAll(db.getLocationsOfLogjob(job).map { it.timestamp }))
    }

    @Test
    fun aStricterJobGoesOnLookingAloneAndTheOthersAreDone() {
        val loose = addJob(interval = 60, accuracy = 100)
        val strict = addJob(interval = 60, accuracy = 20)
        gps = { Seen(accuracy = if (it % 60 < 5) 50f else 10f) }
        runTo(70)
        assertEquals(listOf(0, 60), kept[loose])
        assertEquals(listOf(5, 65), kept[strict])
        assertEquals((0..5) + (60..65), gpsOn)
    }

    @Test
    fun aJobThatFindsNothingForLongDoesNotHoldUpTheOthers() {
        val never = addJob(interval = 30, timeout = 0, accuracy = 1)
        val other = addJob(interval = 60)
        runTo(130)
        assertEquals(emptyList<Int>(), kept[never])
        assertEquals(listOf(0, 60, 120), kept[other])
    }

    @Test
    fun withGpsKeptOnByOneJobTheOthersLookExactlyWhenDue() {
        addJob(interval = 10, timeout = 0, gpsKeptOn = true)
        val other = addJob(interval = 25, timeout = 20)
        runTo(80)
        assertEquals(listOf(0, 25, 50, 75), kept[other])
    }

    @Test
    fun aJobWaitingForMotionDoesNotSetTheBeat() {
        val motion = addJob(interval = 30, timeout = 20, motion = true)
        val other = addJob(interval = 100)
        motionAt = setOf(50, 195)
        runTo(310)
        assertEquals(listOf(0, 50, 195), kept[motion])
        // nearly due at 195: it takes that position too, and stays on its schedule
        assertEquals(listOf(0, 100, 195, 300), kept[other])
        assertEquals(listOf(0, 50, 100, 195, 300), gpsOn)
    }

    @Test
    fun onceItHasSeenMotionAMotionJobSetsTheBeat() {
        val often = addJob(interval = 30, timeout = 20, motion = true)
        runTo(11)
        val seldom = addJob(interval = 90, timeout = 20, motion = true)
        jobChanged(seldom)
        motionAt = (5..300 step 10).toSet()
        runTo(290)
        assertEquals((0..270 step 30).toList(), kept[often])
        // due at 102, 192 and 282
        assertEquals(listOf(12, 90, 180, 270), kept[seldom])
        assertEquals(((0..270 step 30) + 12).sorted(), gpsOn)
    }

    @Test
    fun aSlowerJobDoesNotWaitForAMotionJobsLookThatIsFarOff() {
        val often = addJob(interval = 30, timeout = 20, motion = true)
        runTo(11)
        val seldom = addJob(interval = 90, timeout = 20, motion = true)
        jobChanged(seldom)
        motionAt = setOf(15, 90, 93)
        runTo(150)
        assertEquals(listOf(0, 30, 90, 120), kept[often])
        assertEquals(listOf(12, 102), kept[seldom])
    }

    @Test
    fun turningTheFastestJobOffLetsTheNextOneSetTheBeat() {
        val fast = addJob(interval = 60)
        val slow = addJob(interval = 90)
        runTo(130)
        db.toggleEnabled(db.getLogjob(fast)!!, false)
        jobChanged(fast)
        runTo(380)
        assertEquals(listOf(0, 120, 180, 270, 360), kept[slow])
        assertEquals(listOf(0, 60, 120, 180, 270, 360), gpsOn)
    }

    @Test
    fun turningOneJobOffLeavesTheOtherAlone() {
        val off = addJob(interval = 30, timeout = 20)
        val on = addJob(interval = 60)
        runTo(40)
        db.toggleEnabled(db.getLogjob(off)!!, false)
        jobChanged(off)
        runTo(130)
        assertEquals(listOf(0, 30), kept[off])
        assertEquals(listOf(0, 60, 120), kept[on])
        assertEquals(listOf(0, 30, 60, 120), gpsOn)
    }

    @Test
    fun aJobTurnedOffWhileLookingTurnsGpsOff() {
        val off = addJob(interval = 60)
        addJob(interval = 60).also { gps = { null } }
        val other = jobs.last()
        runTo(5)
        for (job in listOf(off, other)) {
            db.toggleEnabled(db.getLogjob(job)!!, false)
            jobChanged(job)
        }
        runTo(100)
        assertEquals((0..5).toList(), gpsOn)
        assertTrue(kept.values.all { it.isEmpty() })
    }

    // Android's idle mode

    @Test
    fun whileThePhoneDozesTheNextLookUsesAnAlarmThatStillRings() {
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsDeviceIdleMode(true)
        val job = addJob(interval = 60)
        runTo(0)
        assertTrue(shadowOf(alarms).scheduledAlarms.single().isAllowWhileIdle)
        runTo(60)
        assertEquals(listOf(0, 60), kept[job])
    }
}
