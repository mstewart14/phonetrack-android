package net.eneiluj.nextcloud.phonetrack.persistence.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The app's database. Version 20 is the first with Room; versions 1 to 19 were managed by
 * hand-written SQLiteOpenHelper code and are upgraded by [Migrations].
 */
@Database(
    entities = [SessionEntity::class, LogjobEntity::class, LocationEntity::class, SyslogEntity::class],
    version = 20,
)
abstract class PhoneTrackDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun logjobs(): LogjobDao
    abstract fun locations(): LocationDao
    abstract fun syslog(): SyslogDao

    companion object {
        const val NAME = "NEXTCLOUD_PHONETRACK"

        fun build(context: Context, name: String? = NAME): PhoneTrackDatabase {
            val builder = if (name == null) {
                Room.inMemoryDatabaseBuilder(context, PhoneTrackDatabase::class.java)
            } else {
                Room.databaseBuilder(context, PhoneTrackDatabase::class.java, name)
            }
            return builder
                .addMigrations(*Migrations.ALL)
                // TODO step 7: LoggerService still reads the database on the main thread (start,
                // commands, motion triggers, time-outs, notification); move its work onto its
                // logging thread with the Kotlin conversion, then remove this. The screens,
                // SystemLogger and SmsListener no longer need it.
                .allowMainThreadQueries()
                .build()
        }
    }
}
