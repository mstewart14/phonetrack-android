package net.eneiluj.nextcloud.phonetrack.persistence

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.model.LatLon
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.persistence.room.PhoneTrackDatabase
import net.eneiluj.nextcloud.phonetrack.service.SmsStartedJobs
import net.eneiluj.nextcloud.phonetrack.util.JobPasswords
import net.eneiluj.nextcloud.phonetrack.util.StoredPositions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The helper's methods, as the app uses them, over an in-memory Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // Robolectric needs Java 21 for 35+; the build uses 17
class PhoneTrackSQLiteOpenHelperTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val room = PhoneTrackDatabase.build(context, null)
    private val db = PhoneTrackSQLiteOpenHelper.forTesting(context, room)

    @After
    fun tearDown() = room.close()

    private fun job(title: String, enabled: Boolean = false) = DBLogjob(
        0, title, "https://cloud.example", "tok", "Pixel", 10, 3, 20, false, false, false, 0,
        false, enabled, 0, null, null, false,
    )

    private fun position(jobId: Long, time: Long, synced: Boolean = false, currentRun: Boolean = true) =
        DBLogjobLocation(0, jobId, 49.0, -123.0, time, null, null, null, null, null, 50.0, "ua", synced, currentRun)

    @Test
    fun aJobsPasswordFollowsTheJobButNotIntoTheDatabase() {
        val job = job("a").apply { login = "me"; password = "pw" }
        val id = db.addLogjob(job)
        assertEquals("pw", db.getLogjob(id)!!.password)
        assertEquals("pw", db.logjobs.single().password)

        fun save(password: String?) = db.getLogjob(id)!!.let {
            db.updateLogjobAndSync(it, it.title, it.token, it.url, it.deviceName, it.post, 10, 3, 20, false, false, false, 0, it.login, password, false)
        }
        save("new")
        assertEquals("new", db.getLogjob(id)!!.password)

        // deleted, and brought back by Undo
        val deleted = db.getLogjob(id)!!
        db.deleteLogjob(id)
        assertNull(JobPasswords.get(context, id))
        assertEquals(id, db.addLogjob(deleted))
        assertEquals("new", db.getLogjob(id)!!.password)

        save("")
        assertNull(db.getLogjob(id)!!.password)
        db.deleteLogjob(id)
    }

    @Test
    fun onlySentPositionsOverTheLimitGo() {
        val busy = db.addLogjob(job("busy"))
        val quiet = db.addLogjob(job("quiet"))
        for (time in 1L..5) db.addLocation(position(busy, time, synced = true))
        db.addLocation(position(busy, 0, synced = false)) // the oldest, but not sent
        db.addLocation(position(quiet, 1, synced = true))
        assertEquals(3, db.trimSentLocations(2))
        assertEquals(listOf(0L, 4L, 5L), db.getLocationsOfLogjob(busy).map { it.timestamp })
        assertEquals(1, db.getLocationsOfLogjob(quiet).size)
        assertEquals(4, db.locationCount)
        assertEquals(0, db.trimSentLocations(2))
        assertEquals(3, db.trimSentLocations(0)) // busy's two and quiet's one
        assertEquals(listOf(0L), db.getLocationsOfLogjob(busy).map { it.timestamp })
    }

    @Test
    fun storedPositionsAreTrimmedOnceAnHour() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit(commit = true) { putString("storedPositions", "1") }
        val id = db.addLogjob(job("a"))
        fun add() = db.addLocation(position(id, db.locationCount.toLong(), synced = true))
        add(); add()
        val now = 1_800_000_000_000L
        StoredPositions.trimIfDue(context, db, now)
        assertEquals(1, db.locationCount)
        add()
        StoredPositions.trimIfDue(context, db, now + 60_000)
        assertEquals(2, db.locationCount)
        StoredPositions.trimIfDue(context, db, now + 3_600_000)
        assertEquals(1, db.locationCount)
        prefs.edit(commit = true) { clear() }
        assertEquals(10_000, StoredPositions.limit(context))
        for (bad in listOf("", "-1", "1.5", "1000001", "99999999999")) assertNull(bad, StoredPositions.parse(bad))
    }

    @Test
    fun newestPositionsWithinATime() {
        val id = db.addLogjob(job("a"))
        for (time in 1L..5) db.addLocation(position(id, time))
        fun newest(since: Long, limit: Int) = db.getNewestLocationsOfLogjob(id, since, limit).map { it.timestamp }
        assertEquals(listOf(4L, 5L), newest(1, 2))
        assertEquals(listOf(3L, 4L, 5L), newest(3, 10))
        assertEquals("nothing that recent: the newest", listOf(5L), newest(9, 10))
        assertEquals(5, newest(Long.MIN_VALUE, 10).size)
    }

    @Test
    fun activityLogKeepsItsNewestLines() {
        val limit = PhoneTrackSQLiteOpenHelper.SYSLOG_LINES
        val extra = PhoneTrackSQLiteOpenHelper.SYSLOG_TRIM_EVERY
        room.runInTransaction { repeat(limit + 2 * extra) { db.addSyslog("d", "t", "line $it") } }
        val lines = db.getSyslogs(null, null)
        assertTrue("${lines.size}", lines.size in limit..limit + extra)
        assertEquals("line ${limit + 2 * extra - 1}", lines.maxByOrNull { it.id }!!.message)
    }

    @Test
    fun sentPositionsOfAnEarlierRunAreDeleted() {
        val id = db.addLogjob(job("a"))
        db.addLocation(position(id, 1, currentRun = true))
        db.addLocation(position(id, 2, currentRun = false))
        val (current, earlier) = db.getLocationsOfLogjob(id)
        db.setLocationSynced(current.id)
        db.setLocationSynced(earlier.id)
        assertTrue(db.getLocation(current.id)!!.isSynced)
        assertNull(db.getLocation(earlier.id))
        assertEquals(0, db.locationNotSyncedCount)
    }

    @Test
    fun aNewRunDropsSentPositionsAndResetsTheCount() {
        val id = db.addLogjob(job("a"))
        db.addLocation(position(id, 1, synced = true))
        db.addLocation(position(id, 2, synced = false))
        db.incNbSync(db.getLogjob(id)!!)
        db.resetLogjobCurrentRun(id)
        val left = db.getLocationsOfLogjob(id).single()
        assertEquals(2L, left.timestamp)
        assertFalse(left.isCurrentRun)
        assertEquals(1, db.getLogjobLocationNotSyncedCount(id))
        assertEquals(0, db.getLogjobLocationCurrentRunCount(id))
        assertEquals(0, db.getNbSync(id))
    }

    @Test
    fun editingAJobKeepsItsState() {
        val id = db.addLogjob(job("a"))
        val before = db.getLogjob(id)!!
        db.toggleEnabled(before, false)
        db.incNbSync(before)
        db.setLastSyncError(id, 5, "boom")
        db.setLastLocTimestamp(id, 99)
        val edited = db.updateLogjobAndSync(
            before, "renamed", "tok2", "https://other.example", "Phone", true, 60, 5, 30,
            true, false, true, 15, "me", "pw", true,
        )
        assertEquals("renamed", edited.title)
        val stored = db.getLogjob(id)!!
        assertEquals("renamed", stored.title)
        assertEquals("https://other.example", stored.url)
        assertEquals(60, stored.minTime)
        assertTrue(stored.json)
        assertEquals("pw", stored.password)
        assertTrue(stored.isEnabled)
        assertEquals(1, stored.nbSync)
        assertEquals(99L, db.getLastLocTimestamp(id))
        assertEquals("boom", db.getLastSyncError(id).message)
        assertTrue(db.getLastActivationSystemTimestamp(id) > 0)
    }

    @Test
    fun listsCountsAndSearch() {
        db.addLogjob(job("Walks", enabled = true))
        db.addLogjob(job("around town"))
        db.addLogjob(job("bike", enabled = true))
        assertEquals(mapOf("0" to 1, "1" to 2), db.enabledCount)
        assertEquals(listOf("Walks", "around town", "bike").sortedBy { it }, db.searchLogjobs(null).map { it.title }.sortedBy { it })
        assertEquals(listOf("around town"), db.searchLogjobs("TOWN").map { it.title })
        assertEquals(listOf("bike", "around town", "Walks"), db.logjobs.map { it.title }) // newest first
        db.deleteLogjob(db.logjobs.first().id)
        assertEquals(2, db.logjobs.size)
    }

    @Test
    fun privatePlacesAreSavedChangedAndDeleted() {
        val home = db.savePlace(PrivatePlace(0, "Home", 49.25, -123.125, 150))
        db.savePlace(PrivatePlace(0, "work", 49.28, -123.12, 300))
        assertEquals(listOf("Home", "work"), db.places.map { it.name }) // by name, case ignored
        db.savePlace(PrivatePlace(home, "Zoo", 49.0, -123.0, 75))
        assertEquals(listOf("work", "Zoo"), db.places.map { it.name })
        assertEquals(PrivatePlace(home, "Zoo", 49.0, -123.0, 75), db.places.last())
        db.deletePlace(home)
        assertEquals(listOf("work"), db.places.map { it.name })
        val drawn = PrivatePlace.ofOutline(0, "Riverbank", listOf(LatLon(49.25, -123.1), LatLon(49.25, -123.09), LatLon(49.252, -123.09)))
        val id = db.savePlace(drawn)
        assertEquals(drawn.copy(id = id), db.places.first { it.id == id })
    }

    @Test
    fun aJobKeepsWhetherItLeavesOutPrivatePlaces() {
        val id = db.addLogjob(job("a"))
        assertTrue(db.getLogjob(id)!!.skipPlaces) // the default
        val kept = db.addLogjob(job("b").apply { skipPlaces = false })
        assertFalse(db.getLogjob(kept)!!.skipPlaces)
        val before = db.getLogjob(id)!!
        db.updateLogjobAndSync(
            before, "a", "tok", "https://cloud.example", "Pixel", false, 10, 3, 20,
            false, false, false, 0, null, null, false, newSkipPlaces = false,
        )
        assertFalse(db.getLogjob(id)!!.skipPlaces)
        // left out, the setting stays as it was
        db.updateLogjobAndSync(db.getLogjob(id)!!, "renamed", "tok", "https://cloud.example", "Pixel", false, 10, 3, 20,
            false, false, false, 0, null, null, false)
        assertFalse(db.getLogjob(id)!!.skipPlaces)
    }

    @Test
    fun aJobStartedBySmsIsForgottenOnceOffOrDeleted() {
        val id = db.addLogjob(job("a"))
        val other = db.addLogjob(job("b"))
        SmsStartedJobs.add(context, id)
        SmsStartedJobs.add(context, other)
        db.toggleEnabled(db.getLogjob(id)!!, false) // on: still started by SMS
        assertTrue(SmsStartedJobs.has(context, id))
        db.toggleEnabled(db.getLogjob(id)!!, false) // off
        assertFalse(SmsStartedJobs.has(context, id))
        db.deleteLogjob(other)
        assertFalse(SmsStartedJobs.has(context, other))
    }

    @Test
    fun deletingAJobDeletesItsPositions() {
        val id = db.addLogjob(job("a"))
        db.addLocation(position(id, 1))
        db.deleteLogjob(id)
        assertNull(db.getLogjob(id))
        assertEquals(0, db.locationNotSyncedCount)
    }

    @Test
    fun syslogBounds() {
        db.addSyslog("d", "t", "first")
        assertEquals(1, db.getSyslogs(null, null).size)
        assertEquals(0, db.getSyslogs(Int.MAX_VALUE, null).size)
        assertEquals(1, db.getSyslogs(0, Int.MAX_VALUE).size)
        db.clearSyslog()
        assertTrue(db.getSyslogs(null, null).isEmpty())
    }

    @Test
    fun sessions() {
        val dbSession = net.eneiluj.nextcloud.phonetrack.model.DBSession(0, "tok", "walks", "https://c", "pub", false, true)
        val id = db.addSession(dbSession)
        assertNotNull(db.getSession(id))
        assertEquals("walks", db.getSession(id)!!.name)
        assertEquals("tok", db.tokenMap.keys.single())
        assertEquals(1, db.sessionsPublic.size)
        db.updateSession(id, net.eneiluj.nextcloud.phonetrack.model.DBSession(0, "tok", "renamed", "https://c", "pub", true, false))
        assertEquals("renamed", db.getSession(id)!!.name)
        assertTrue(db.sessionsNotShared.isEmpty())
        db.deleteSession(id)
        assertTrue(db.sessions.isEmpty())
    }
}
