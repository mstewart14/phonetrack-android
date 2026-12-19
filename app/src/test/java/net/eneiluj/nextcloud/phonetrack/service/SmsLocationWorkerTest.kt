package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.location.Location
import android.location.LocationManager
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager

/** What's texted back when there's no fresh GPS position. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [SmsLocationWorkerTest.OnePartSms::class])
class SmsLocationWorkerTest {

    /** Robolectric has no SMS service to ask how to split a text. */
    @Implements(SmsManager::class)
    class OnePartSms : ShadowSmsManager() {
        @Implementation
        fun divideMessage(text: String): ArrayList<String> = arrayListOf(text)
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val locations = app.getSystemService(LocationManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val now = System.currentTimeMillis()
    private val jobs = mutableListOf<Long>()

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(
            Manifest.permission.SEND_SMS, Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        SmsLocationWorker.timeoutSeconds = 1
    }

    // the database is kept across tests
    @After
    fun cleanUp() {
        jobs.forEach(db::deleteLogjob)
        SmsLocationWorker.timeoutSeconds = 120
    }

    private fun logged(lat: Double, minutesAgo: Long) {
        val job = DBLogjob(0, "Walks", "https://example.com", "", "Pixel", 10, 3, 20, false, false, false, 0, false, false, 0, null, null, false)
        val id = db.addLogjob(job).also { jobs += it }
        for (older in listOf(0, 60)) {
            val time = now / 1000 - (minutesAgo + older) * 60
            db.addLocation(DBLogjobLocation(0, id, lat + older, -123.0, time, null, null, null, 12.0, null, 50.0, "ua", true, true))
        }
    }

    private fun remembered(provider: String, lat: Double, minutesAgo: Long) {
        shadowOf(locations).setProviderEnabled(provider, true)
        shadowOf(locations).setLastKnownLocation(provider, Location(provider).apply {
            latitude = lat
            longitude = -123.0
            time = now - minutesAgo * 60_000
        })
    }

    /** Answers a request and gives back everything texted. */
    private fun reply(): String {
        runBlocking {
            TestListenableWorkerBuilder<SmsLocationWorker>(app, workDataOf("from" to "+16045550101")).build().doWork()
        }
        val open = shadowOf(shadowOf(notifications).allNotifications.single().contentIntent).savedIntent
        return SentSms.take(app, open.getStringExtra(LogjobsListViewActivity.PARAM_SMSINFO_ID)!!)!!.content
    }

    @Test
    fun withGpsOffTheNewestLoggedPositionIsSent() {
        logged(48.0, minutesAgo = 300)
        logged(49.0, minutesAgo = 180)
        val reply = reply()
        assertTrue(reply, reply.startsWith("PhoneTrack failed to get position because GPS service is disabled\nLast known position, from "))
        assertTrue(reply, "(3 hours ago):" in reply || "(3 hr. ago):" in reply)
        assertTrue(reply, "Accuracy: 12.00 m" in reply)
        assertTrue(reply, "geo:49.0000000,-123.0000000" in reply)
    }

    @Test
    fun aNewerPositionTheSystemRemembersWins() {
        logged(49.0, minutesAgo = 180)
        remembered(LocationManager.NETWORK_PROVIDER, 50.0, minutesAgo = 5)
        assertTrue("geo:50.0000000," in reply())
    }

    @Test
    fun anOlderPositionTheSystemRemembersDoesnt() {
        logged(49.0, minutesAgo = 5)
        remembered(LocationManager.NETWORK_PROVIDER, 50.0, minutesAgo = 180)
        assertTrue("geo:49.0000000," in reply())
    }

    @Test
    fun whenGpsFindsNothingInTimeTheLastPositionIsSent() {
        shadowOf(locations).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        logged(49.0, minutesAgo = 20)
        val reply = reply()
        assertTrue(reply, reply.startsWith("PhoneTrack failed to get position after 1 seconds\nLast known position, from "))
        assertTrue(reply, "geo:49.0000000," in reply)
    }

    @Test
    fun withNoPositionAtAllItSaysWhy() {
        val reply = reply()
        assertTrue(reply, reply.startsWith("PhoneTrack failed to get position because GPS service is disabled\n\n* Battery"))
        assertFalse(reply, "geo:" in reply)
    }

    @Test
    fun withoutLocationPermissionNoOldPositionIsSent() {
        logged(49.0, minutesAgo = 5)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        val reply = reply()
        assertTrue(reply, reply.startsWith("PhoneTrack failed to get location permission"))
        assertFalse(reply, "49.0" in reply)
        assertEquals(1, shadowOf(notifications).allNotifications.size)
    }
}
