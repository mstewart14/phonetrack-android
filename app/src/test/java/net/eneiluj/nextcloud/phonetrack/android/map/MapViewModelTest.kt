package net.eneiluj.nextcloud.phonetrack.android.map

import android.app.Application
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Job maps, the whole-session switch and Phone only, without a server: only the phone's points are read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapViewModelTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val jobs = mutableListOf<Long>()
    private var sessionId = 0L
    private val models = mutableListOf<MapViewModel>()

    @Before
    fun setUp() {
        prefs.edit {
            putString(SettingsActivity.SETTINGS_URL, URL)
            // nothing here may ask the server
            putBoolean(MapViewModel.PREF_PHONE_ONLY, true)
        }
        // the helpers are kept across tests, with the first test's context and so its settings
        PreferenceManager.getDefaultSharedPreferences(db.context).edit { putString(SettingsActivity.SETTINGS_URL, URL) }
        sessionId = db.addSession(DBSession(0, TOKEN, "Family", URL, null, false, false))
    }

    // the database and settings are kept across tests
    @After
    fun cleanUp() {
        models.forEach(MapViewModel::stopPolling)
        jobs.forEach(db::deleteLogjob)
        db.deleteSession(sessionId)
        prefs.edit { clear() }
        PreferenceManager.getDefaultSharedPreferences(db.context).edit { remove(SettingsActivity.SETTINGS_URL) }
    }

    private fun job(title: String, device: String, phonetrack: Boolean = true): Long {
        val job = DBLogjob(
            0, title, URL, if (phonetrack) TOKEN else "", device, 10, 3, 20, false, false, false, 0,
            false, false, 0, null, null, false,
        )
        return db.addLogjob(job).also { id ->
            jobs += id
            for (time in 1L..3) db.addLocation(DBLogjobLocation(0, id, 49.0, -123.0, time, null, null, null, null, null, 50.0, "ua", true, true))
        }
    }

    /** Database work runs on a background thread, then resumes on the main looper. */
    private fun runUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
        }
        assertTrue("timed out", condition())
    }

    private fun model(sessionId: Long, jobId: Long = 0, wholeSession: Boolean = false) = MapViewModel(app).also {
        models += it
        it.open(sessionId, jobId, wholeSession)
        it.startPolling()
    }

    private fun MapViewModel.names() = state.devices.map { it.name }

    @Test
    fun aJobMapShowsTheJobAndCanWidenToItsSession() {
        val pixel = job("Walks", "Pixel")
        job("Tablet walks", "Tablet")
        val model = model(0, pixel)
        runUntil { model.state.devices.isNotEmpty() }
        assertEquals(listOf("Pixel"), model.names())
        assertEquals("Walks", model.state.title)
        assertTrue(model.state.jobMap && model.state.canShowSession && model.state.phoneView)
        assertEquals(3, model.state.devices.single().count)

        model.setWholeSession(true)
        runUntil { model.state.devices.size == 2 }
        assertEquals(listOf("Pixel", "Tablet"), model.names())
        assertEquals("Family", model.state.title)
        assertEquals("Pixel", model.state.selected)

        model.setWholeSession(false)
        runUntil { model.state.devices.size == 1 }
        assertEquals(listOf("Pixel"), model.names())
        assertNull(model.state.selected)
    }

    @Test
    fun aShortcutCanOpenAJobMapOnItsSession() {
        val pixel = job("Walks", "Pixel")
        val model = model(0, pixel, wholeSession = true)
        runUntil { model.state.devices.isNotEmpty() }
        assertTrue(model.state.wholeSession)
        assertEquals("Pixel", model.state.selected)
    }

    @Test
    fun aCustomJobHasAMapOfItsOwn() {
        val custom = job("Home server", "", phonetrack = false)
        val model = model(0, custom)
        runUntil { model.state.devices.isNotEmpty() }
        assertFalse(model.state.canShowSession)
        // no device name: its title
        assertEquals(listOf("Home server"), model.names())

        // kept on the phone, under the job: there's no server to save it on
        model.chooseColor("Home server", "#1E88E5")
        assertEquals("#1E88E5", prefs.getString("${MapViewModel.PREF_COLOR}job_$custom", null))
        assertEquals("#1E88E5", model.state.devices.single().color)
        assertTrue(model.state.devices.single().colorChosen)
    }

    @Test
    fun phoneOnlyIsRememberedForSessionMaps() {
        prefs.edit { putBoolean(MapViewModel.PREF_PHONE_ONLY, false) }
        val model = MapViewModel(app).also { models += it }
        assertFalse(model.state.phoneOnly)
        model.setPhoneOnly(true)
        assertTrue(prefs.getBoolean(MapViewModel.PREF_PHONE_ONLY, false))
        assertTrue(MapViewModel(app).state.phoneOnly)
    }

    @Test
    fun aMissingJobClosesTheMap() {
        val model = model(0, Long.MAX_VALUE)
        runUntil { model.state.missing }
    }

    private companion object {
        const val URL = "https://cloud.example"
        const val TOKEN = "maptesttoken"
    }
}
