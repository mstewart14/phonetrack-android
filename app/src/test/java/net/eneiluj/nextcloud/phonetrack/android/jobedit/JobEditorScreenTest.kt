package net.eneiluj.nextcloud.phonetrack.android.jobedit

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JobEditorScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private class FakeHost : JobEditorHost {
        var finished: Long? = null
        var closed = false
        override fun testConnection(url: String, allowHttp: Boolean) = Unit
        override fun shareDevice(url: String, token: String, deviceName: String) = Unit
        override fun toast(message: String) = Unit
        override fun finished(changedId: Long?) {
            finished = changedId
            closed = true
        }
    }

    /** Database work runs on a background thread, then resumes on the main looper. */
    private fun runUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
        }
        compose.waitForIdle()
    }

    @Test
    fun newMapsJobCanOnlyBeSavedOnceItHasATitle() {
        val model = JobEditorViewModel(
            app, JobKind.MAPS, 0,
            { DBLogjob(0, "", "", "", "", 60, 5, 50, false, false, false, 30, false, false, 0, null, null, false) },
            sigMotionSupported = false,
        )
        val host = FakeHost()
        compose.setContent { PhoneTrackTheme { JobEditorScreen(model, "New job", host, onBack = {}) } }
        runUntil { model.form != null }

        compose.onNodeWithTag("save").assertIsNotEnabled()
        compose.onNodeWithText("Title").performTextInput("Walks")
        compose.onNodeWithTag("save").assertIsEnabled().performClick()
        runUntil { host.closed }

        val id = host.finished
        assertNotNull(id)
        val job = PhoneTrackSQLiteOpenHelper.getInstance(app).getLogjob(id!!)!!
        assertEquals("Walks", job.title)
        assertEquals(30, job.locationRequestTimeout)
    }

    @Test
    fun presetFillsTheFields() {
        val model = JobEditorViewModel(
            app, JobKind.MAPS, 0,
            { DBLogjob(0, "T", "", "", "", 60, 5, 50, false, false, false, 30, false, false, 0, null, null, false) },
            sigMotionSupported = false,
        )
        compose.setContent { PhoneTrackTheme { JobEditorScreen(model, "New job", FakeHost(), onBack = {}) } }
        runUntil { model.form != null }

        compose.onNodeWithText("Preconfigured profiles").performScrollTo().performClick()
        compose.onNodeWithText("Walk profile").performClick()
        compose.waitForIdle()
        assertEquals("10", model.form!!.minTime)
        assertEquals("20", model.form!!.minAccuracy)
    }
}
