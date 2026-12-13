package net.eneiluj.nextcloud.phonetrack.persistence.room

import android.content.Context
import android.os.Build
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.eneiluj.nextcloud.phonetrack.util.JobPasswords

/**
 * The app's database. Version 20 is the first with Room; versions 1 to 19 were managed by
 * hand-written SQLiteOpenHelper code and are upgraded by [Migrations]. Version 21
 * moved the jobs' passwords out, to [JobPasswords]; 22 added private places, 23 their outlines.
 */
@Database(
    entities = [SessionEntity::class, LogjobEntity::class, LocationEntity::class, SyslogEntity::class, PlaceEntity::class],
    version = 23,
)
abstract class PhoneTrackDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun logjobs(): LogjobDao
    abstract fun locations(): LocationDao
    abstract fun syslog(): SyslogDao
    abstract fun places(): PlaceDao

    companion object {
        const val NAME = "NEXTCLOUD_PHONETRACK"

        fun build(context: Context, name: String? = NAME): PhoneTrackDatabase {
            val builder = if (name == null) {
                Room.inMemoryDatabaseBuilder(context, PhoneTrackDatabase::class.java)
            } else {
                Room.databaseBuilder(context, PhoneTrackDatabase::class.java, name)
            }
            builder.addMigrations(*Migrations.all { jobId, password -> JobPasswords.set(context, jobId, password) })
            // Robolectric tests set up and check their data on the main thread; the app never does
            if (Build.FINGERPRINT == "robolectric") builder.allowMainThreadQueries()
            return builder.build()
        }
    }
}
