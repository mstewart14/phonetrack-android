package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import android.telephony.SmsManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Jobs started by text, for a phone that may be lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [SmsLocationWorkerTest.OnePartSms::class])
class SmsStartTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private var job = 0L

    @After
    fun cleanUp() = db.deleteLogjob(job)

    private fun lastReply(): String =
        shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams.text

    private fun startByText(alreadyOn: Boolean) {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        job = db.addLogjob(DBLogjob(0, "Sms start", "https://track.example/s", "", "", 60, 0, 50, false, false, false, 30, false, alreadyOn, 0, null, null, false))
        SmsListener().startOrStopLogjobs(app, true, "+15550100", "Sms start")
        assertTrue(db.getLogjob(job)!!.isEnabled)
        assertTrue(SmsStartedJobs.has(app, job))
        val told = shadowOf(app).nextStartedService
        assertEquals(LoggerService::class.java.name, told.component?.className)
        assertEquals(job, told.getLongExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, 0))
    }

    @Test
    fun startsAJobThatWasOff() {
        startByText(alreadyOn = false)
        assertEquals("1 logjobs have been started", lastReply())
    }

    /** Battery Saver may have been holding it back: the logging service has to look again. */
    @Test
    fun wakesAJobThatWasAlreadyOn() {
        startByText(alreadyOn = true)
        assertEquals("Log jobs started: 0. Already on: 1", lastReply())
    }

    @Test
    fun saysWhenNoJobHasTheName() {
        shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
        SmsListener().startOrStopLogjobs(app, true, "+15550100", "Nowhere")
        assertEquals("No log job is called \"Nowhere\"", lastReply())
    }

    @Test
    fun aJobCreatedByTextCountsAsStartedByText() {
        val session = db.addSession(DBSession(0, "token", "Sms session", "https://cloud.example", null, false, false))
        try {
            val before = db.logjobs.map { it.id }
            SmsListener().createLogjob(app, "+15550100", 60)
            job = db.logjobs.map { it.id }.single { it !in before }
            assertTrue(SmsStartedJobs.has(app, job))
        } finally {
            db.deleteSession(session)
        }
    }
}
