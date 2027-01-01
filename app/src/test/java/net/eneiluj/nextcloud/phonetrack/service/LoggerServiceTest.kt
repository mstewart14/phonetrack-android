package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** The service does its work on its logging thread; these let it finish before going on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoggerServiceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val locations = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val created = mutableListOf<Long>()
    private var service: ServiceController<LoggerService>? = null

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
    }

    @After
    fun cleanUp() {
        // the logging thread quits once the service is destroyed: wait for it, don't settle it
        service?.let {
            val thread = loggingLooper(it)?.thread
            it.destroy()
            thread?.join(5000)
        }
        assertFalse("still running", LoggerService.isRunning())
        created.forEach(db::deleteLogjob)
        places.forEach(db::deletePlace)
        prefs.edit {
            remove("locationProviders")
            remove("powerSavingAware")
            remove("jumpFilter")
            remove("jumpMaxSpeedKmh")
        }
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsPowerSaveMode(false)
    }

    private val places = mutableListOf<Long>()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)

    private fun addJob(enabled: Boolean, skipPlaces: Boolean = true, minDistance: Int = 0, minAccuracy: Int = 50): Long =
        db.addLogjob(DBLogjob(0, "Logger test", "https://track.example/l", "", "", 60, minDistance, minAccuracy, false, false, false, 30, false, enabled, 0, null, null, false, skipPlaces))
            .also { created += it }

    private fun start(): LoggerService = Robolectric.buildService(LoggerService::class.java).create().startCommand(0, 1)
        .also { service = it }.get()

    private fun waitUntil(condition: () -> Boolean) {
        repeat(100) {
            settle(service)
            if (condition()) return
        }
        assertTrue("timed out", condition())
    }

    private fun gpsFix(lat: Double, accuracy: Float) = fix(LocationManager.GPS_PROVIDER, lat, accuracy)

    private fun fix(provider: String, lat: Double, accuracy: Float) = Location(provider).apply {
        latitude = lat
        longitude = -123.1
        this.accuracy = accuracy
        time = System.currentTimeMillis()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }

    @Test
    fun aGoodGpsFixIsSavedAndABadOneIsNot() {
        val job = addJob(enabled = true)
        start()
        waitUntil { LoggerService.isRunning() }

        shadowOf(locations).simulateLocation(gpsFix(49.2, accuracy = 500f))
        // updates are asked for at most once a second
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        shadowOf(locations).simulateLocation(gpsFix(49.1, accuracy = 5f))

        waitUntil { db.getLocationsOfLogjob(job).isNotEmpty() }
        val saved = db.getLocationsOfLogjob(job)
        assertEquals(1, saved.size)
        assertEquals(49.1, saved.single().lat, 1e-9)
    }

    /** GPS and network are both on, but only the network finds a position. */
    private fun useGpsAndNetwork() {
        prefs.edit { putString("locationProviders", "3") }
        shadowOf(locations).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
    }

    /** Network positions come in, then the 30 s time-out passes; again until [condition] holds. */
    private fun networkFixesUntil(vararg fixes: Pair<Double, Float>, condition: () -> Boolean) = waitUntil {
        for ((lat, accuracy) in fixes) {
            shadowOf(locations).simulateLocation(fix(LocationManager.NETWORK_PROVIDER, lat, accuracy))
            settle(service)
            ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        }
        settle(service)
        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)
        settle(service)
        condition()
    }

    // networkFixesUntil settles the logging thread after each step, so when one job has its
    // position, every job has had its time-out, whatever order the service handles them in

    @Test
    fun anInaccurateNetworkPositionIsNotUsedAfterTheTimeout() {
        useGpsAndNetwork()
        val loose = addJob(enabled = true, minAccuracy = 5000)
        val strict = addJob(enabled = true, minAccuracy = 100)
        start()
        waitUntil { LoggerService.isRunning() }

        networkFixesUntil(49.1 to 3000f) { db.getLocationsOfLogjob(loose).isNotEmpty() }
        assertTrue(db.getLocationsOfLogjob(strict).isEmpty())
    }

    @Test
    fun aLaterInaccurateNetworkPositionDoesNotReplaceAGoodOne() {
        useGpsAndNetwork()
        val job = addJob(enabled = true, minAccuracy = 100)
        start()
        waitUntil { LoggerService.isRunning() }

        networkFixesUntil(49.1 to 20f, 49.3 to 3000f) { db.getLocationsOfLogjob(job).isNotEmpty() }
        assertEquals(49.1, db.getLocationsOfLogjob(job).first().lat, 1e-9)
    }

    @Test
    fun aNetworkPositionTooCloseToTheLastIsNotUsedAfterTheTimeout() {
        useGpsAndNetwork()
        val any = addJob(enabled = true)
        val far = addJob(enabled = true, minDistance = 1000)
        start()
        waitUntil { LoggerService.isRunning() }
        networkFixesUntil(49.1 to 20f) { db.getLocationsOfLogjob(any).size == 1 }
        assertEquals(1, db.getLocationsOfLogjob(far).size)

        // both look again once the interval is over, 11 m away; asked until then, as an alarm would
        networkFixesUntil(49.1001 to 20f) {
            service!!.withIntent(Intent(app, LoggerService::class.java).putExtra(LoggerService.GET_NEXT_POINT, true)).startCommand(0, 2)
            db.getLocationsOfLogjob(any).size == 2
        }
        assertEquals(1, db.getLocationsOfLogjob(far).size)
    }

    @Test
    fun aFixInAPrivatePlaceIsLeftOutUnlessTheJobKeepsIt() {
        // 100 m from the fix, which is give or take 5 m
        places += db.savePlace(PrivatePlace(0, "Home", 49.1009, -123.1, 150))
        val leavesOut = addJob(enabled = true)
        val keeps = addJob(enabled = true, skipPlaces = false)
        val bySms = addJob(enabled = true).also { SmsStartedJobs.add(app, it) }
        start()
        waitUntil { LoggerService.isRunning() }

        shadowOf(locations).simulateLocation(gpsFix(49.1, accuracy = 5f))

        waitUntil { db.getLocationsOfLogjob(keeps).isNotEmpty() && db.getLocationsOfLogjob(bySms).isNotEmpty() }
        settle(service)
        assertTrue(db.getLocationsOfLogjob(leavesOut).isEmpty())
    }

    @Test
    fun theJumpLimitsComeFromTheSettings() {
        assertEquals(JumpFilter.Limits(70.0, 4.0), JumpLimits.limits(app))
        prefs.edit { putString("jumpMaxSpeedKmh", "900") }
        assertEquals(JumpFilter.Limits(250.0, 4.0), JumpLimits.limits(app))
        prefs.edit { putBoolean("jumpFilter", false) }
        assertEquals(null, JumpLimits.limits(app))
    }

    private fun batterySaver(on: Boolean) {
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(power).setIsPowerSaveMode(on)
        app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun batterySaverStopsJobsWhenSetToExceptThoseStartedBySms() {
        prefs.edit { putBoolean("powerSavingAware", true) }
        batterySaver(true)
        val held = addJob(enabled = true)
        val bySms = addJob(enabled = true).also { SmsStartedJobs.add(app, it) }
        start()
        waitUntil { LoggerService.isRunning() }

        shadowOf(locations).simulateLocation(gpsFix(49.1, accuracy = 5f))
        waitUntil { db.getLocationsOfLogjob(bySms).isNotEmpty() }
        settle(service)
        assertTrue(db.getLocationsOfLogjob(held).isEmpty())
        // held back on purpose: the permission isn't missing
        assertTrue(shadowOf(app).broadcastIntents.none { it.action == LoggerService.BROADCAST_LOCATION_PERMISSION_DENIED })

        batterySaver(false)
        waitUntil {
            shadowOf(locations).simulateLocation(gpsFix(49.2, accuracy = 5f))
            ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
            db.getLocationsOfLogjob(held).isNotEmpty()
        }
    }

    @Test
    fun batterySaverChangesNothingUnlessSetTo() {
        batterySaver(true)
        val job = addJob(enabled = true)
        start()
        waitUntil { LoggerService.isRunning() }
        shadowOf(locations).simulateLocation(gpsFix(49.1, accuracy = 5f))
        waitUntil { db.getLocationsOfLogjob(job).isNotEmpty() }
    }

    @Test
    fun withNoJobEnabledTheServiceStopsItself() {
        addJob(enabled = false)
        val logger = start()
        waitUntil { shadowOf(logger).isStoppedBySelf }
        assertFalse(LoggerService.isRunning())
    }

    @Test
    fun disablingTheLastJobStopsTheService() {
        val job = addJob(enabled = true)
        val logger = start()
        waitUntil { LoggerService.isRunning() }

        db.getLogjob(job)!!.let { db.toggleEnabled(it, false) }
        service!!.withIntent(
            Intent(app, LoggerService::class.java)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, job),
        ).startCommand(0, 2)
        waitUntil { shadowOf(logger).isStoppedBySelf }
    }
}
