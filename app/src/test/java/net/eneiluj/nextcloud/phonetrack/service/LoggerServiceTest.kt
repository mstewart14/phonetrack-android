package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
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

/** The service does its work on its logging thread; these wait for it. */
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
        service?.destroy()
        waitUntil { !LoggerService.isRunning() }
        created.forEach(db::deleteLogjob)
        places.forEach(db::deletePlace)
    }

    private val places = mutableListOf<Long>()

    private fun addJob(enabled: Boolean, skipPlaces: Boolean = true): Long =
        db.addLogjob(DBLogjob(0, "Logger test", "https://track.example/l", "", "", 60, 0, 50, false, false, false, 30, false, enabled, 0, null, null, false, skipPlaces))
            .also { created += it }

    private fun start(): LoggerService = Robolectric.buildService(LoggerService::class.java).create().startCommand(0, 1)
        .also { service = it }.get()

    private fun waitUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
        }
        assertTrue("timed out", condition())
    }

    private fun gpsFix(lat: Double, accuracy: Float) = Location(LocationManager.GPS_PROVIDER).apply {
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
        Thread.sleep(200)
        val saved = db.getLocationsOfLogjob(job)
        assertEquals(1, saved.size)
        assertEquals(49.1, saved.single().lat, 1e-9)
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
        Thread.sleep(200)
        assertTrue(db.getLocationsOfLogjob(leavesOut).isEmpty())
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
