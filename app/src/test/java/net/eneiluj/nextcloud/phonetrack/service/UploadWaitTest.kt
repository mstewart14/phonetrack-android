package net.eneiluj.nextcloud.phonetrack.service

import android.app.Application
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Sending by bunch, with a maximum wait. Nothing listens at the job's address: an error means it tried to send. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UploadWaitTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val workManager get() = WorkManager.getInstance(app)
    private var job = 0L

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        prefs.edit(commit = true) { clear().putString(app.getString(R.string.pref_key_group_sync), "10") }
        job = db.addLogjob(DBLogjob(0, "Wait test", "https://127.0.0.1:1/l", "", "", 60, 0, 50, false, false, false, 30, false, true, 0, null, null, false, true))
    }

    @After
    fun cleanUp() {
        db.deleteLogjob(job)
        prefs.edit(commit = true) { clear() }
    }

    private fun addPosition(minutesAgo: Long) = db.addLocation(
        DBLogjobLocation(0, job, 49.5, -123.25, System.currentTimeMillis() / 1000 - minutesAgo * 60, null, null, null, null, null, null, null, false, true)
    )

    private fun setMaxWait(minutes: String) = prefs.edit(commit = true) { putString(app.getString(R.string.pref_key_group_sync_max_wait), minutes) }

    private fun works(name: String) = workManager.getWorkInfosForUniqueWork(name).get()
    private fun waiting() = works("upload-waiting-$job").filter { it.state == WorkInfo.State.ENQUEUED }
    private fun tried() = db.getLastSyncError(job).timestamp != 0L

    /** Lets the network constraint of the work under [name] be met, and waits for it to finish. */
    private fun run(name: String) {
        val id = works(name).first { !it.state.isFinished }.id
        val driver = WorkManagerTestInitHelper.getTestDriver(app)!!
        driver.setAllConstraintsMet(id)
        driver.setInitialDelayMet(id)
        repeat(200) {
            if (workManager.getWorkInfoById(id).get()?.state?.isFinished != false) return
            Thread.sleep(25)
            ShadowLooper.idleMainLooper()
        }
        assertTrue("$name didn't finish", false)
    }

    private fun upload() {
        UploadWorker.request(app, job)
        run("upload-$job")
    }

    @Test
    fun secondsToWaitCountsFromTheOldest() {
        assertEquals(900L, UploadWorker.secondsToWait(1000, 15, 1000))
        assertEquals(1L, UploadWorker.secondsToWait(1000, 15, 1899))
        assertEquals(0L, UploadWorker.secondsToWait(1000, 15, 1900))
        assertEquals(0L, UploadWorker.secondsToWait(1000, 15, 99999))
        assertEquals("clock put back", 900L, UploadWorker.secondsToWait(99999, 15, 1000))
    }

    @Test
    fun aFewNewPositionsWaitForTheRestOfTheTime() {
        addPosition(5)
        addPosition(0)
        upload()
        assertEquals(false, tried())
        val delay = waiting().single().initialDelayMillis / 1000
        assertTrue("$delay", delay in 590..600)
    }

    @Test
    fun theMaximumWaitIsConfigurable() {
        setMaxWait("60")
        addPosition(16)
        upload()
        assertEquals(false, tried())
        val delay = waiting().single().initialDelayMillis / 1000
        assertTrue("$delay", delay in 2630..2640)
    }

    @Test
    fun oldPositionsAreSentThoughTheBunchIsNotFull() {
        addPosition(16)
        addPosition(0)
        upload()
        assertEquals(true, tried())
        assertEquals(0, waiting().size)
    }

    @Test
    fun withoutALimitOnlyTheBunchCounts() {
        setMaxWait("0")
        addPosition(600)
        upload()
        assertEquals(false, tried())
        assertEquals(0, waiting().size)
        repeat(9) { addPosition(0) }
        upload()
        assertEquals(true, tried())
    }

    @Test
    fun aFullBunchCancelsTheWait() {
        addPosition(0)
        upload()
        assertEquals(1, waiting().size)
        repeat(9) { addPosition(0) }
        upload()
        assertEquals(true, tried())
        assertEquals(0, waiting().size)
    }

    @Test
    fun syncingByHandSendsEverything() {
        addPosition(0)
        UploadWorker.requestEverything(app)
        run("upload-everything")
        assertEquals(true, tried())
    }

    @Test
    fun aWaitingRunThatIsEarlySchedulesTheNext() {
        addPosition(5)
        upload()
        val first = waiting().single().id
        run("upload-waiting-$job")
        assertEquals(WorkInfo.State.SUCCEEDED, workManager.getWorkInfoById(first).get()?.state ?: WorkInfo.State.SUCCEEDED)
        assertNotEquals(first, waiting().single().id)
    }
}
