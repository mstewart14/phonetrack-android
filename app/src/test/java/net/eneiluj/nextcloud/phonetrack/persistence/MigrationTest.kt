package net.eneiluj.nextcloud.phonetrack.persistence

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import net.eneiluj.nextcloud.phonetrack.persistence.room.Migrations
import net.eneiluj.nextcloud.phonetrack.persistence.room.PhoneTrackDatabase
import net.eneiluj.nextcloud.phonetrack.persistence.room.PlaceEntity
import net.eneiluj.nextcloud.phonetrack.util.JobPasswords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Databases as the app before Room made them (the old helper's exact CREATE statements), with
 * the kinds of values the old code wrote, upgraded to Room and checked row by row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // Robolectric needs Java 21 for 35+; the build uses 17
class MigrationTest {

    private val name = "migration-test"
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val passwords = mutableMapOf<Long, String>()
    private val migrations = Migrations.all { id, password -> passwords.put(id, password); true }

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), PhoneTrackDatabase::class.java)

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun version19KeepsEveryRowAndValue() {
        oldDatabase(19) { db ->
            db.execSQL("INSERT INTO SESSIONS (ID, NAME, NEXTURL, PUBLICTOKEN, ISFROMSHARE, ISPUBLIC, TOKEN) VALUES (3, 'walks', 'https://cloud.example', 'pub', '1', '0', 'tok')")
            // the old code stored booleans as the strings "1"/"0"; a null where it read a 0
            db.execSQL("INSERT INTO LOGJOBS (ID, TITLE, URL, DEVICENAME, MINTIME, MINDISTANCE, MINACCURACY, KEEPGPSON, POST, JSON, ENABLED, NBSYNC, LASTSYNC, LASTLOC, LASTACTIVATIONSYSTEM, LASTACTIVATIONGPS, LASTSYNCERRTIME, LASTSYNCERR, TOKEN, LOGIN, PASSWORD, USESIGMOTION, USESIGMOTIONMIXED, LOCTIMEOUT) " +
                "VALUES (7, 'Log to phonetrack', 'https://cloud.example', 'Pixel', 10, 3, 20, '1', '0', '1', '1', 6842, 1700000100, 1700000200, 1700000000, 1700000001, 0, '', 'tok', 'me', 'secret', '0', '1', NULL)")
            db.execSQL("INSERT INTO LOCATIONS (ID, LOGJOBID, LAT, LON, TIME, BEARING, ALTITUDE, SPEED, ACCURACY, SATELLITES, USERAGENT, SYNCED, CURRENTRUN, BATTERY) VALUES (41, 7, 49.25, -123.125, 1700000200, 90.5, 12.0, 1.5, 4.0, 9, 'ua', 1, 1, 77.0)")
            db.execSQL("INSERT INTO LOCATIONS (ID, LOGJOBID, LAT, LON, TIME, SYNCED, CURRENTRUN) VALUES (42, 7, 49.5, -123.5, 1700000300, 0, 1)")
            db.execSQL("INSERT INTO SYSLOG (TAG, MESSAGE, LEVEL, TIMESTAMP) VALUES ('t', 'hello', 'd', 1700000400)")
            // ids already given out and deleted must not come back
            db.execSQL("UPDATE sqlite_sequence SET seq = 7601 WHERE name = 'LOCATIONS'")
        }
        helper.runMigrationsAndValidate(name, 21, true, *migrations).close()

        val room = PhoneTrackDatabase.build(context, name)
        try {
            val session = room.sessions().get(3)!!
            assertEquals("walks", session.name)
            assertEquals("tok", session.token)
            assertEquals("pub", session.publicToken)
            assertTrue(session.isFromShare)
            assertFalse(session.isPublic)

            val job = room.logjobs().get(7)!!
            assertEquals("Log to phonetrack", job.title)
            assertEquals("Pixel", job.deviceName)
            assertEquals(10, job.minTime)
            assertEquals(20, job.minAccuracy)
            assertTrue(job.keepGpsOn)
            assertFalse(job.post)
            assertTrue(job.json)
            assertTrue(job.enabled)
            assertEquals(6842, job.nbSync)
            assertEquals(1700000200L, job.lastLoc)
            assertEquals("me", job.login)
            assertEquals(mapOf(7L to "secret"), passwords)
            assertTrue(job.useSignificantMotionMixed)
            assertEquals(0, job.locationTimeout) // was null: read as 0 before too

            val full = room.locations().get(41)!!
            assertEquals(49.25, full.lat, 0.0)
            assertEquals(-123.125, full.lon, 0.0)
            assertEquals(90.5, full.bearing!!, 0.0)
            assertEquals(9L, full.satellites)
            assertEquals(77.0, full.battery!!, 0.0)
            assertTrue(full.synced)
            val sparse = room.locations().get(42)!!
            assertNull(sparse.altitude)
            assertNull(sparse.satellites)
            assertNull(sparse.battery)
            assertFalse(sparse.synced)
            assertEquals(1, room.locations().notSyncedCount())

            assertEquals(listOf("hello"), room.syslog().between(Long.MIN_VALUE, Long.MAX_VALUE).map { it.message })

            // the next position gets a new id, past every one given out before
            val next = room.locations().insert(sparse.copy(id = 0))
            assertEquals(7602L, next)
        } finally {
            room.close()
        }
    }

    @Test
    fun version15RunsTheOldUpgradeStepsFirst() {
        oldDatabase(15) { db ->
            db.execSQL("INSERT INTO LOGJOBS (TITLE, URL, TOKEN, DEVICENAME, MINTIME, MINDISTANCE, MINACCURACY, ENABLED) VALUES ('old', 'https://x', 't', 'd', 60, 0, 50, 1)")
            db.execSQL("INSERT INTO LOCATIONS (LOGJOBID, LAT, LON, TIME) VALUES (1, 1.0, 2.0, 3)")
        }
        helper.runMigrationsAndValidate(name, 21, true, *migrations).close()

        val room = PhoneTrackDatabase.build(context, name)
        try {
            val job = room.logjobs().all().single()
            assertEquals("old", job.title)
            assertNull(job.login) // added by the old version-17 step
            assertFalse(job.json) // added by the old version-18 step
            assertEquals(0L, job.lastActivationGps) // added by the old version-16 step
            assertEquals(1, room.locations().notSyncedCount())
            assertTrue(room.syslog().between(Long.MIN_VALUE, Long.MAX_VALUE).isEmpty()) // table made by the version-19 step
        } finally {
            room.close()
        }
    }

    private fun version20(): Unit = helper.createDatabase(name, 20).use { db ->
        for ((id, password) in listOf(3 to "'pw three'", 4 to "NULL", 5 to "''")) {
            db.execSQL("INSERT INTO LOGJOBS (ID, TITLE, MINTIME, MINDISTANCE, MINACCURACY, KEEPGPSON, POST, JSON, ENABLED, NBSYNC, LASTSYNC, LASTLOC, LASTACTIVATIONSYSTEM, LASTACTIVATIONGPS, LASTSYNCERRTIME, LOGIN, PASSWORD, USESIGMOTION, USESIGMOTIONMIXED, LOCTIMEOUT) " +
                "VALUES ($id, 'job $id', 10, 0, 50, 0, 1, 0, 1, 12, 0, 0, 0, 0, 0, 'me', $password, 0, 0, 59)")
        }
        db.execSQL("UPDATE sqlite_sequence SET seq = 9 WHERE name = 'LOGJOBS'")
    }

    @Test
    fun version20PasswordsMoveOutOfTheDatabase() {
        version20()
        // as the app opens it: they go to the file that isn't backed up
        val room = PhoneTrackDatabase.build(context, name)
        try {
            val job = room.logjobs().get(3)!!
            assertEquals("job 3", job.title)
            assertEquals("me", job.login)
            assertEquals(12, job.nbSync)
            assertEquals(3, room.logjobs().all().size)
            assertEquals("pw three", JobPasswords.get(context, 3))
            assertNull(JobPasswords.get(context, 4))
            assertNull(JobPasswords.get(context, 5))
            assertEquals(10L, room.logjobs().insert(job.copy(id = 0))) // ids aren't reused
            room.query("PRAGMA table_info(LOGJOBS)", null).use {
                while (it.moveToNext()) assertFalse(it.getString(1) == "PASSWORD")
            }
        } finally {
            room.close()
        }
        val file = context.getDatabasePath(name).readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("still in the file", file.contains("pw three"))
    }

    @Test
    fun aPasswordThatCannotBeSavedStaysInTheDatabase() {
        version20()
        val failing = Migrations.all { _, _ -> false }
        assertThrows(IllegalStateException::class.java) { helper.runMigrationsAndValidate(name, 21, true, *failing) }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(20, db.version)
            db.rawQuery("SELECT PASSWORD FROM LOGJOBS WHERE ID = 3", null).use {
                it.moveToFirst()
                assertEquals("pw three", it.getString(0))
            }
        }
    }

    @Test
    fun version21JobsLeaveOutPrivatePlaces() {
        helper.createDatabase(name, 21).use { db ->
            db.execSQL("INSERT INTO LOGJOBS (ID, TITLE, MINTIME, MINDISTANCE, MINACCURACY, KEEPGPSON, POST, JSON, ENABLED, NBSYNC, LASTSYNC, LASTLOC, LASTACTIVATIONSYSTEM, LASTACTIVATIONGPS, LASTSYNCERRTIME, LOGIN, USESIGMOTION, USESIGMOTIONMIXED, LOCTIMEOUT) " +
                "VALUES (3, 'job 3', 10, 0, 50, 0, 1, 0, 1, 12, 0, 0, 0, 0, 0, 'me', 0, 0, 59)")
        }
        helper.runMigrationsAndValidate(name, 22, true, *migrations).close()

        val room = PhoneTrackDatabase.build(context, name)
        try {
            val job = room.logjobs().get(3)!!
            assertEquals("job 3", job.title)
            assertTrue(job.skipPlaces)
            assertTrue(room.places().all().isEmpty())
            val id = room.places().insert(PlaceEntity(name = "Home", lat = 49.25, lon = -123.125, radius = 150))
            assertEquals(listOf("Home"), room.places().all().map { it.name })
            room.places().delete(id)
            assertTrue(room.places().all().isEmpty())
        } finally {
            room.close()
        }
    }

    @Test
    fun version22PlacesStayCircles() {
        helper.createDatabase(name, 22).use { db ->
            db.execSQL("INSERT INTO PLACES (ID, NAME, LAT, LON, RADIUS) VALUES (1, 'home', 49.25, -123.1, 2000)")
        }
        helper.runMigrationsAndValidate(name, 23, true, *migrations).close()
        val room = PhoneTrackDatabase.build(context, name)
        try {
            assertEquals(listOf(PlaceEntity(1, "home", 49.25, -123.1, 2000, null)), room.places().all())
        } finally {
            room.close()
        }
    }

    /** A database at [version] with the old helper's tables (and fill run on it). */
    private fun oldDatabase(version: Int, fill: (SQLiteDatabase) -> Unit) {
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        db.execSQL("CREATE TABLE SESSIONS ( ID INTEGER PRIMARY KEY AUTOINCREMENT, NAME TEXT, NEXTURL TEXT, PUBLICTOKEN TEXT, ISFROMSHARE INTEGER DEFAULT 0, ISPUBLIC INTEGER DEFAULT 1, TOKEN TEXT)")
        val logjobColumns = mutableListOf(
            "ID INTEGER PRIMARY KEY AUTOINCREMENT", "TITLE TEXT", "URL TEXT", "DEVICENAME TEXT", "MINTIME INTEGER",
            "MINDISTANCE INTEGER", "MINACCURACY INTEGER", "KEEPGPSON INTEGER DEFAULT 0", "POST INTEGER DEFAULT 0",
            "ENABLED INTEGER DEFAULT 0", "NBSYNC INTEGER DEFAULT 0", "LASTSYNC INTEGER DEFAULT 0",
            "LASTLOC INTEGER DEFAULT 0", "LASTSYNCERRTIME INTEGER DEFAULT 0", "LASTSYNCERR TEXT", "TOKEN TEXT",
            "USESIGMOTION INTEGER DEFAULT 0", "USESIGMOTIONMIXED INTEGER DEFAULT 0", "LOCTIMEOUT INTEGER",
        )
        if (version >= 16) logjobColumns += listOf("LASTACTIVATIONSYSTEM INTEGER DEFAULT 0", "LASTACTIVATIONGPS INTEGER DEFAULT 0")
        if (version >= 17) logjobColumns += listOf("LOGIN TEXT DEFAULT NULL", "PASSWORD TEXT DEFAULT NULL")
        if (version >= 18) logjobColumns += "JSON INTEGER DEFAULT 0"
        db.execSQL("CREATE TABLE LOGJOBS ( ${logjobColumns.joinToString(", ")})")
        db.execSQL("CREATE TABLE LOCATIONS ( ID INTEGER PRIMARY KEY AUTOINCREMENT, LOGJOBID INTEGER, LAT FLOAT, LON FLOAT, TIME INTEGER, BEARING FLOAT, ALTITUDE FLOAT, SPEED FLOAT, ACCURACY FLOAT, SATELLITES INTEGER, USERAGENT TEXT, SYNCED INTEGER DEFAULT 0, CURRENTRUN INTEGER DEFAULT 0, BATTERY FLOAT)")
        if (version >= 19) {
            db.execSQL("CREATE TABLE SYSLOG ( ID INTEGER PRIMARY KEY AUTOINCREMENT, TAG VARCHAR(64), MESSAGE TEXT, LEVEL VARCHAR(1), TIMESTAMP INTEGER)")
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS SESSIONS_TOKEN_idx ON SESSIONS(TOKEN)")
        db.execSQL("CREATE INDEX IF NOT EXISTS LOGJOBS_TOKEN_idx ON LOGJOBS(TOKEN)")
        fill(db)
        db.version = version
        db.close()
    }
}
