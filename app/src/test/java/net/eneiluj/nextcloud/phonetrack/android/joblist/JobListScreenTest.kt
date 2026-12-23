package net.eneiluj.nextcloud.phonetrack.android.joblist

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JobListScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val pins = TrustedCertificates.get(app)
    private val http = AllowedHttpAddresses.get(app)

    private class FakeHost : JobListHost {
        val opened = mutableListOf<Long>()
        override fun openJob(id: Long, kind: JobKind) { opened += id }
        override fun newJob(kind: JobKind) = Unit
        override fun newSession(name: String) = Unit
        override fun openMap(sessionId: Long) = Unit
        override fun openJobMap(jobId: Long) = Unit
        override fun openAccount() = Unit
        override fun openSettings() = Unit
        override fun openAbout() = Unit
        override fun refresh() = Unit
        override val hasAccount = false
        override val lastMapSession = -1L
    }

    private val host = FakeHost()
    private val created = mutableListOf<Long>()

    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val autostartTitle = "Start logging when the phone restarts?"

    // the tests about the Auto start question turn it back on
    @Before
    fun dontAskAutostart() = prefs.edit {
        remove("autostart")
        putBoolean(PREF_AUTOSTART_ASKED, true)
    }

    private fun askAutostart() = prefs.edit { remove(PREF_AUTOSTART_ASKED) }

    // the database, pins and allowed addresses are kept across tests
    @After
    fun cleanUp() {
        created.forEach(db::deleteLogjob)
        pins.remove("selfsigned.example")
        http.remove("plain.example:8080")
    }

    private fun add(title: String, url: String, enabled: Boolean = false): Long =
        db.addLogjob(DBLogjob(0, title, url, "", "", 60, 5, 50, false, false, false, 30, false, enabled, 0, null, null, false))
            .also { created += it }

    /** Database work runs on a background thread, then resumes on the main looper. */
    private fun runUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
        }
        compose.waitForIdle()
    }

    private fun show(): JobListViewModel {
        val model = JobListViewModel(app)
        compose.setContent { PhoneTrackTheme { JobListScreen(model, host, SnackbarHostState(), refreshing = false) } }
        model.refresh()
        runUntil { model.rows != null }
        return model
    }

    @Test
    fun listsAndFiltersJobs() {
        val on = add("Joblist walks", "https://track.example/a", enabled = true)
        add("Joblist drives", "https://track.example/b")
        val model = show()
        compose.onNodeWithText("Joblist walks").assertExists()
        compose.onNodeWithText("Joblist drives").assertExists().performClick()
        assertEquals(created[1], host.opened.single())

        model.select(JobFilter.ENABLED)
        runUntil { model.rows?.none { it.id == created[1] } == true }
        assertTrue(model.rows!!.any { it.id == on })
        compose.onNodeWithText("Joblist drives").assertDoesNotExist()

        model.select(JobFilter.ALL)
        model.search("ST DRI")
        runUntil { model.rows?.size == 1 }
        compose.onNodeWithText("Joblist drives").assertExists()
    }

    @Test
    fun activeJobsAreNotDeleted() {
        val on = add("Joblist walks", "https://track.example/a", enabled = true)
        val model = show()
        model.requestDelete(listOf(on))
        runUntil { false }
        assertNotNull(db.getLogjob(on))
        assertNull(model.pendingDelete)
    }

    @Test
    fun deletingTheLastJobOfAnAddressOffersToForgetItsTrust() {
        val selfSigned = add("Joblist NAS", "https://selfsigned.example/log")
        val plain = add("Joblist plain", "http://plain.example:8080/log")
        add("Joblist other", "https://track.example/a")
        pins.trust("selfsigned.example", HeldCertificate.Builder().commonName("nas").build().certificate)
        http.set("http://plain.example:8080/", true)
        val model = show()

        model.requestDelete(listOf(selfSigned, plain))
        runUntil { model.pendingDelete != null }
        compose.onNodeWithText("Delete 2 log jobs?").assertExists()
        compose.onNodeWithText("• the certificate you trusted for selfsigned.example").assertExists()
        compose.onNodeWithText("• unencrypted HTTP to plain.example:8080").assertExists()
        compose.onNodeWithText("Delete").performClick()
        // the jobs go first and the trust right after: wait for both
        runUntil {
            db.getLogjob(selfSigned) == null && db.getLogjob(plain) == null &&
                pins.get("selfsigned.example") == null && !http.isAllowed("http://plain.example:8080/")
        }
        assertNull(pins.get("selfsigned.example"))
        assertFalse(http.isAllowed("http://plain.example:8080/"))

        // Undo puts back the jobs and the trust
        runUntil { compose.onAllNodesWithTextCount("Undo") > 0 }
        compose.onNodeWithText("Undo").performClick()
        runUntil { db.getLogjob(selfSigned) != null && db.getLogjob(plain) != null }
        assertNotNull(pins.get("selfsigned.example"))
        assertTrue(http.isAllowed("http://plain.example:8080/"))
    }

    @Test
    fun trustCanBeKeptWhenDeleting() {
        val selfSigned = add("Joblist NAS", "https://selfsigned.example/log")
        pins.trust("selfsigned.example", HeldCertificate.Builder().commonName("nas").build().certificate)
        val model = show()
        model.requestDelete(listOf(selfSigned))
        runUntil { model.pendingDelete != null }
        compose.onNodeWithText("Delete the log job?").assertExists()
        compose.onNodeWithText("Forget them too (you'll be asked again if you need them)").performClick()
        compose.onNodeWithText("Delete").performClick()
        runUntil { db.getLogjob(selfSigned) == null }
        assertNotNull(pins.get("selfsigned.example"))
    }

    @Test
    fun switchingAJobOnAsksAboutAutostartOnce() {
        askAutostart()
        val id = add("Joblist walks", "https://track.example/a")
        val model = show()
        compose.onNodeWithText(autostartTitle).assertDoesNotExist()

        model.toggle(id)
        runUntil { model.askAutostart }
        compose.onNodeWithText(autostartTitle).assertExists()
        compose.onNodeWithText("No").performClick()
        compose.onNodeWithText(autostartTitle).assertDoesNotExist()
        assertFalse(prefs.getBoolean("autostart", false))

        // off and on again: not asked again
        model.toggle(id)
        runUntil { !model.rows!!.single { it.id == id }.enabled }
        assertFalse(model.rows!!.single { it.id == id }.enabled)
        model.toggle(id)
        runUntil { model.rows!!.single { it.id == id }.enabled }
        assertTrue(model.rows!!.single { it.id == id }.enabled)
        assertFalse(model.askAutostart)
    }

    @Test
    fun aJobAlreadyOnAsksAndYesTurnsAutostartOn() {
        askAutostart()
        add("Joblist walks", "https://track.example/a", enabled = true)
        val model = show()
        runUntil { model.askAutostart }
        compose.onNodeWithText("Yes").performClick()
        assertTrue(prefs.getBoolean("autostart", false))
        assertFalse(model.askAutostart)
    }

    @Test
    fun autostartOnIsNotAskedAbout() {
        askAutostart()
        prefs.edit { putBoolean("autostart", true) }
        add("Joblist walks", "https://track.example/a", enabled = true)
        val model = show()
        assertEquals(1, model.counts.enabled)
        compose.onNodeWithText(autostartTitle).assertDoesNotExist()
    }

    @Test
    fun saysWhenBatterySaverStopsLogging() {
        val power = org.robolectric.Shadows.shadowOf(app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
        val text = "Battery Saver is on, so logging is stopped"
        prefs.edit { putBoolean("powerSavingAware", true) }
        try {
            add("Joblist saver", "https://track.example/b", enabled = true)
            val model = show()
            compose.onNodeWithText(text, substring = true).assertDoesNotExist()
            power.setIsPowerSaveMode(true)
            model.refresh()
            runUntil { model.batterySaver != null }
            compose.onNodeWithText(text, substring = true).assertExists()
        } finally {
            power.setIsPowerSaveMode(false)
            prefs.edit { remove("powerSavingAware") }
        }
    }

    /** How many times the logging service was told about a changed job. */
    private fun serviceUpdates(): Int {
        var n = 0
        while (org.robolectric.Shadows.shadowOf(app).nextStartedService != null) n++
        return n
    }

    @Test
    fun swipingRightTogglesOnce() {
        val id = add("Joblist swiped", "https://track.example/s")
        val model = show()
        serviceUpdates()
        compose.onNodeWithTag("row-$id").performTouchInput { swipeRight(startX = left + 10f, endX = right, durationMillis = 400) }
        compose.mainClock.advanceTimeBy(2000)
        runUntil { db.getLogjob(id)?.isEnabled == true }
        // let any repeat happen: switching on adds the status line, changing the row's height
        repeat(20) {
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
            compose.waitForIdle()
        }
        assertTrue(db.getLogjob(id)!!.isEnabled)
        assertEquals(1, serviceUpdates())
        assertTrue(model.rows!!.single { it.id == id }.enabled)
    }

    @Test
    fun swipingLeftAsksToDeleteOnce() {
        val id = add("Joblist swiped away", "https://track.example/d")
        show()
        compose.onNodeWithTag("row-$id").performTouchInput { swipeLeft(startX = right - 10f, endX = left, durationMillis = 400) }
        compose.mainClock.advanceTimeBy(2000)
        // the row goes in the background, then the service is told back on the main thread:
        // wait for both, or a busy machine counts before the second step
        runUntil { db.getLogjob(id) == null && org.robolectric.Shadows.shadowOf(app).peekNextStartedService() != null }
        assertEquals(1, serviceUpdates())
        compose.onNodeWithText("Undo").assertExists()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
