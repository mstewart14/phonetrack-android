package net.eneiluj.nextcloud.phonetrack.persistence

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.persistence.room.PhoneTrackDatabase
import net.eneiluj.nextcloud.phonetrack.util.JobPasswords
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
