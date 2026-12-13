package net.eneiluj.nextcloud.phonetrack.persistence.room

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * From the hand-written database (versions 1 to 19) to Room (20), and Room's own upgrades since.
 *
 * The old upgrade steps run first, as the old code ran them, so an install of any age has
 * every column. Then each table is rebuilt in the shape Room expects (the same columns, now
 * with NOT NULL where the app never stored a null) and its rows copied across, ids included.
 */
object Migrations {

    /** Every migration; [savePassword] stores a job's password (version 21) and says if it's safely saved. */
    fun all(savePassword: (jobId: Long, password: String) -> Boolean): Array<Migration> =
        arrayOf(*beforeRoom, passwordsOut(savePassword), PRIVATE_PLACES, PLACE_OUTLINES)

    private val beforeRoom: Array<Migration> = (1..19).map { from ->
        object : Migration(from, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                legacyUpgrade(db, from)
                toRoom(db)
            }
        }
    }.toTypedArray()

    /** From 21 to 22: private places, and each job leaves them out (on, as the default). */
    private val PRIVATE_PLACES = object : Migration(21, 22) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `LOGJOBS` ADD COLUMN `SKIPPLACES` INTEGER NOT NULL DEFAULT 1")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `PLACES` (`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`NAME` TEXT NOT NULL, `LAT` REAL NOT NULL, `LON` REAL NOT NULL, `RADIUS` INTEGER NOT NULL)"
            )
        }
    }

    /** From 22 to 23: a place may be a drawn outline instead of a circle. */
    private val PLACE_OUTLINES = object : Migration(22, 23) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `PLACES` ADD COLUMN `OUTLINE` TEXT")
        }
    }

    /**
     * From 20 to 21: each job's password goes to [savePassword] and the column goes. If one can't
     * be saved the upgrade fails, leaving the database as it was, and is tried again next time.
     */
    private fun passwordsOut(savePassword: (Long, String) -> Boolean) = object : Migration(20, 21) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // the old table's pages are overwritten, not just marked free
            db.query("PRAGMA secure_delete = ON").close()
            db.query("SELECT ID, PASSWORD FROM LOGJOBS WHERE PASSWORD IS NOT NULL AND PASSWORD <> ''").use {
                while (it.moveToNext()) check(savePassword(it.getLong(0), it.getString(1))) { "couldn't save a job's password" }
            }
            rebuild(
                db, "LOGJOBS",
                "`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `TITLE` TEXT, `URL` TEXT, `DEVICENAME` TEXT, " +
                    "`MINTIME` INTEGER NOT NULL, `MINDISTANCE` INTEGER NOT NULL, `MINACCURACY` INTEGER NOT NULL, " +
                    "`KEEPGPSON` INTEGER NOT NULL, `POST` INTEGER NOT NULL, `JSON` INTEGER NOT NULL, `ENABLED` INTEGER NOT NULL, " +
                    "`NBSYNC` INTEGER NOT NULL, `LASTSYNC` INTEGER NOT NULL, `LASTLOC` INTEGER NOT NULL, " +
                    "`LASTACTIVATIONSYSTEM` INTEGER NOT NULL, `LASTACTIVATIONGPS` INTEGER NOT NULL, " +
                    "`LASTSYNCERRTIME` INTEGER NOT NULL, `LASTSYNCERR` TEXT, `TOKEN` TEXT, `LOGIN` TEXT, " +
                    "`USESIGMOTION` INTEGER NOT NULL, `USESIGMOTIONMIXED` INTEGER NOT NULL, `LOCTIMEOUT` INTEGER NOT NULL",
                listOf(
                    "ID", "TITLE", "URL", "DEVICENAME", "MINTIME" to "0", "MINDISTANCE" to "0", "MINACCURACY" to "0",
                    "KEEPGPSON" to "0", "POST" to "0", "JSON" to "0", "ENABLED" to "0", "NBSYNC" to "0", "LASTSYNC" to "0",
                    "LASTLOC" to "0", "LASTACTIVATIONSYSTEM" to "0", "LASTACTIVATIONGPS" to "0", "LASTSYNCERRTIME" to "0",
                    "LASTSYNCERR", "TOKEN", "LOGIN", "USESIGMOTION" to "0", "USESIGMOTIONMIXED" to "0",
                    "LOCTIMEOUT" to "0",
                ),
            )
        }
    }

    /** The old SQLiteOpenHelper.onUpgrade, unchanged. */
    private fun legacyUpgrade(db: SupportSQLiteDatabase, oldVersion: Int) {
        if (oldVersion < 9) db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN KEEPGPSON INTEGER DEFAULT 0")
        if (oldVersion < 10) {
            db.execSQL("ALTER TABLE SESSIONS ADD COLUMN PUBLICTOKEN TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE SESSIONS ADD COLUMN ISFROMSHARE INTEGER DEFAULT 0")
        }
        if (oldVersion < 11) db.execSQL("ALTER TABLE LOCATIONS ADD COLUMN USERAGENT TEXT DEFAULT NULL")
        if (oldVersion < 12) db.execSQL("ALTER TABLE SESSIONS ADD COLUMN ISPUBLIC INTEGER DEFAULT 1")
        if (oldVersion < 13) {
            db.execSQL("ALTER TABLE LOCATIONS ADD COLUMN SYNCED INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE LOCATIONS ADD COLUMN CURRENTRUN INTEGER DEFAULT 0")
        }
        if (oldVersion < 14) {
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN USESIGMOTION INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN LOCTIMEOUT INTEGER")
        }
        if (oldVersion < 15) db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN USESIGMOTIONMIXED INTEGER DEFAULT 0")
        if (oldVersion < 16) {
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN LASTACTIVATIONSYSTEM INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN LASTACTIVATIONGPS INTEGER DEFAULT 0")
        }
        if (oldVersion < 17) {
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN LOGIN TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN PASSWORD TEXT DEFAULT NULL")
        }
        if (oldVersion < 18) db.execSQL("ALTER TABLE LOGJOBS ADD COLUMN JSON INTEGER DEFAULT 0")
        if (oldVersion < 19) {
            db.execSQL("CREATE TABLE SYSLOG (ID INTEGER PRIMARY KEY AUTOINCREMENT, TAG VARCHAR(64), MESSAGE TEXT, LEVEL VARCHAR(1), TIMESTAMP INTEGER)")
        }
    }

    private fun toRoom(db: SupportSQLiteDatabase) {
        rebuild(
            db, "SESSIONS",
            "`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `NAME` TEXT, `NEXTURL` TEXT, `PUBLICTOKEN` TEXT, " +
                "`ISFROMSHARE` INTEGER NOT NULL, `ISPUBLIC` INTEGER NOT NULL, `TOKEN` TEXT",
            listOf("ID", "NAME", "NEXTURL", "PUBLICTOKEN", "ISFROMSHARE" to "0", "ISPUBLIC" to "1", "TOKEN"),
        )
        rebuild(
            db, "LOGJOBS",
            "`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `TITLE` TEXT, `URL` TEXT, `DEVICENAME` TEXT, " +
                "`MINTIME` INTEGER NOT NULL, `MINDISTANCE` INTEGER NOT NULL, `MINACCURACY` INTEGER NOT NULL, " +
                "`KEEPGPSON` INTEGER NOT NULL, `POST` INTEGER NOT NULL, `JSON` INTEGER NOT NULL, `ENABLED` INTEGER NOT NULL, " +
                "`NBSYNC` INTEGER NOT NULL, `LASTSYNC` INTEGER NOT NULL, `LASTLOC` INTEGER NOT NULL, " +
                "`LASTACTIVATIONSYSTEM` INTEGER NOT NULL, `LASTACTIVATIONGPS` INTEGER NOT NULL, " +
                "`LASTSYNCERRTIME` INTEGER NOT NULL, `LASTSYNCERR` TEXT, `TOKEN` TEXT, `LOGIN` TEXT, `PASSWORD` TEXT, " +
                "`USESIGMOTION` INTEGER NOT NULL, `USESIGMOTIONMIXED` INTEGER NOT NULL, `LOCTIMEOUT` INTEGER NOT NULL",
            listOf(
                "ID", "TITLE", "URL", "DEVICENAME", "MINTIME" to "0", "MINDISTANCE" to "0", "MINACCURACY" to "0",
                "KEEPGPSON" to "0", "POST" to "0", "JSON" to "0", "ENABLED" to "0", "NBSYNC" to "0", "LASTSYNC" to "0",
                "LASTLOC" to "0", "LASTACTIVATIONSYSTEM" to "0", "LASTACTIVATIONGPS" to "0", "LASTSYNCERRTIME" to "0",
                "LASTSYNCERR", "TOKEN", "LOGIN", "PASSWORD", "USESIGMOTION" to "0", "USESIGMOTIONMIXED" to "0",
                "LOCTIMEOUT" to "0",
            ),
        )
        rebuild(
            db, "LOCATIONS",
            "`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `LOGJOBID` INTEGER NOT NULL, `LAT` REAL NOT NULL, " +
                "`LON` REAL NOT NULL, `TIME` INTEGER NOT NULL, `BEARING` REAL, `ALTITUDE` REAL, `SPEED` REAL, " +
                "`ACCURACY` REAL, `SATELLITES` INTEGER, `USERAGENT` TEXT, `SYNCED` INTEGER NOT NULL, " +
                "`CURRENTRUN` INTEGER NOT NULL, `BATTERY` REAL",
            listOf(
                "ID", "LOGJOBID" to "0", "LAT" to "0", "LON" to "0", "TIME" to "0", "BEARING", "ALTITUDE", "SPEED",
                "ACCURACY", "SATELLITES", "USERAGENT", "SYNCED" to "0", "CURRENTRUN" to "0", "BATTERY",
            ),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_LOCATIONS_LOGJOBID` ON `LOCATIONS` (`LOGJOBID`)")
        rebuild(
            db, "SYSLOG",
            "`ID` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `TAG` TEXT, `MESSAGE` TEXT, `LEVEL` TEXT, `TIMESTAMP` INTEGER NOT NULL",
            listOf("ID", "TAG", "MESSAGE", "LEVEL", "TIMESTAMP" to "0"),
        )
    }

    /**
     * Recreates [table] with [columnsSql], copying every row. Each column is its name, or its name
     * and the value a null becomes (what the old code read a null as). The id counter carries
     * over, so an id is never given out twice.
     */
    private fun rebuild(db: SupportSQLiteDatabase, table: String, columnsSql: String, columns: List<Any>) {
        val names = columns.map { if (it is Pair<*, *>) it.first as String else it as String }
        val values = columns.map { if (it is Pair<*, *>) "COALESCE(`${it.first}`, ${it.second})" else "`$it`" }
        val nextId = db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", arrayOf(table)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        }
        db.execSQL("CREATE TABLE `${table}_NEW` ($columnsSql)")
        db.execSQL(
            "INSERT INTO `${table}_NEW` (${names.joinToString { "`$it`" }}) SELECT ${values.joinToString()} FROM `$table`"
        )
        db.execSQL("DROP TABLE `$table`")
        db.execSQL("ALTER TABLE `${table}_NEW` RENAME TO `$table`")
        if (nextId != null) {
            db.execSQL("UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = ?", arrayOf<Any>(nextId, table))
            db.execSQL(
                "INSERT INTO sqlite_sequence (name, seq) SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = ?)",
                arrayOf<Any>(table, nextId, table),
            )
        }
    }
}
