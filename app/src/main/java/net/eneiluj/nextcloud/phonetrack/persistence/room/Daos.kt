package net.eneiluj.nextcloud.phonetrack.persistence.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert fun insert(session: SessionEntity): Long
    @Update fun update(session: SessionEntity): Int
    @Query("SELECT * FROM SESSIONS ORDER BY ID ASC") fun all(): List<SessionEntity>
    @Query("SELECT * FROM SESSIONS WHERE ISFROMSHARE = 0 ORDER BY ID ASC") fun notShared(): List<SessionEntity>
    @Query("SELECT * FROM SESSIONS WHERE ISPUBLIC = 1 ORDER BY ID ASC") fun publicOnes(): List<SessionEntity>
    @Query("SELECT * FROM SESSIONS WHERE ID = :id") fun get(id: Long): SessionEntity?
    @Query("DELETE FROM SESSIONS WHERE ID = :id") fun delete(id: Long)
    @Query("DELETE FROM SESSIONS") fun deleteAll()
}

/** How many jobs are on (true) and off (false). */
data class EnabledCount(val enabled: Boolean, val count: Int)

/** When a job last failed to send, and why. */
data class SyncErrorRow(
    @androidx.room.ColumnInfo(name = "LASTSYNCERRTIME") val time: Long,
    @androidx.room.ColumnInfo(name = "LASTSYNCERR") val text: String?,
)

@Dao
interface LogjobDao {
    @Insert fun insert(logjob: LogjobEntity): Long
    @Update fun update(logjob: LogjobEntity): Int
    @Query("SELECT * FROM LOGJOBS ORDER BY ID DESC") fun all(): List<LogjobEntity>
    @Query("SELECT * FROM LOGJOBS WHERE ID = :id") fun get(id: Long): LogjobEntity?

    @Query("SELECT * FROM LOGJOBS WHERE TITLE LIKE :pattern OR URL LIKE :pattern OR DEVICENAME LIKE :pattern ORDER BY TITLE")
    fun search(pattern: String): List<LogjobEntity>

    @Query("SELECT * FROM LOGJOBS ORDER BY TITLE") fun allByTitle(): List<LogjobEntity>

    @Query("SELECT ENABLED AS enabled, COUNT(*) AS count FROM LOGJOBS GROUP BY ENABLED ORDER BY ENABLED")
    fun enabledCounts(): List<EnabledCount>

    @Query("UPDATE LOGJOBS SET ENABLED = :enabled WHERE ID = :id") fun setEnabled(id: Long, enabled: Boolean)
    @Query("UPDATE LOGJOBS SET NBSYNC = :nbSync WHERE ID = :id") fun setNbSync(id: Long, nbSync: Int)
    @Query("SELECT COALESCE(SUM(NBSYNC), 0) FROM LOGJOBS") fun totalNbSync(): Int

    @Query("UPDATE LOGJOBS SET LASTLOC = :ts WHERE ID = :id") fun setLastLoc(id: Long, ts: Long)
    @Query("SELECT COALESCE((SELECT LASTLOC FROM LOGJOBS WHERE ID = :id), 0)") fun lastLoc(id: Long): Long
    @Query("UPDATE LOGJOBS SET LASTACTIVATIONSYSTEM = :ts WHERE ID = :id") fun setLastActivationSystem(id: Long, ts: Long)
    @Query("SELECT COALESCE((SELECT LASTACTIVATIONSYSTEM FROM LOGJOBS WHERE ID = :id), 0)") fun lastActivationSystem(id: Long): Long
    @Query("UPDATE LOGJOBS SET LASTACTIVATIONGPS = :ts WHERE ID = :id") fun setLastActivationGps(id: Long, ts: Long)
    @Query("SELECT COALESCE((SELECT LASTACTIVATIONGPS FROM LOGJOBS WHERE ID = :id), 0)") fun lastActivationGps(id: Long): Long
    @Query("UPDATE LOGJOBS SET LASTSYNC = :ts WHERE ID = :id") fun setLastSync(id: Long, ts: Long)
    @Query("SELECT COALESCE((SELECT LASTSYNC FROM LOGJOBS WHERE ID = :id), 0)") fun lastSync(id: Long): Long
    @Query("UPDATE LOGJOBS SET LASTSYNCERRTIME = :ts, LASTSYNCERR = :message WHERE ID = :id")
    fun setLastSyncError(id: Long, ts: Long, message: String?)
    @Query("SELECT LASTSYNCERRTIME, LASTSYNCERR FROM LOGJOBS WHERE ID = :id") fun lastSyncError(id: Long): SyncErrorRow?

    @Query("DELETE FROM LOGJOBS WHERE ID = :id") fun delete(id: Long)
}

@Dao
interface LocationDao {
    @Insert fun insert(location: LocationEntity): Long
    @Query("SELECT * FROM LOCATIONS WHERE ID = :id") fun get(id: Long): LocationEntity?
    @Query("SELECT * FROM LOCATIONS WHERE LOGJOBID = :logjobId ORDER BY TIME ASC") fun ofLogjob(logjobId: Long): List<LocationEntity>
    @Query("SELECT * FROM LOCATIONS WHERE LOGJOBID = :logjobId AND SYNCED = 0 ORDER BY TIME ASC") fun toSync(logjobId: Long): List<LocationEntity>
    @Query("SELECT * FROM LOCATIONS WHERE LOGJOBID = :logjobId AND CURRENTRUN = 1 ORDER BY TIME ASC") fun currentRun(logjobId: Long): List<LocationEntity>
    @Query("SELECT COUNT(*) FROM LOCATIONS WHERE LOGJOBID = :logjobId AND CURRENTRUN = 1") fun currentRunCount(logjobId: Long): Int
    @Query("SELECT COUNT(*) FROM LOCATIONS WHERE LOGJOBID = :logjobId AND SYNCED = 0") fun notSyncedCount(logjobId: Long): Int
    @Query("SELECT COUNT(*) FROM LOCATIONS WHERE SYNCED = 0") fun notSyncedCount(): Int
    @Query("SELECT COUNT(*) FROM LOCATIONS") fun count(): Int

    /** A job's newest [limit] positions from [since] (seconds) on, oldest first. */
    @Query("SELECT * FROM (SELECT * FROM LOCATIONS WHERE LOGJOBID = :logjobId AND TIME >= :since ORDER BY TIME DESC LIMIT :limit) ORDER BY TIME ASC")
    fun newest(logjobId: Long, since: Long, limit: Int): List<LocationEntity>

    /** Deletes a job's sent positions but the newest [keep]; those not sent yet stay. */
    @Query(
        "DELETE FROM LOCATIONS WHERE LOGJOBID = :logjobId AND SYNCED = 1 AND ID NOT IN " +
            "(SELECT ID FROM LOCATIONS WHERE LOGJOBID = :logjobId AND SYNCED = 1 ORDER BY TIME DESC, ID DESC LIMIT :keep)",
    )
    fun trimSent(logjobId: Long, keep: Int): Int

    /** Marks a position sent; one from an earlier run is no longer needed, so it goes. */
    @Transaction
    fun setSynced(id: Long) {
        markSynced(id)
        deleteIfOldRun(id)
    }
    @Query("UPDATE LOCATIONS SET SYNCED = 1 WHERE ID = :id") fun markSynced(id: Long)
    @Query("DELETE FROM LOCATIONS WHERE ID = :id AND CURRENTRUN = 0") fun deleteIfOldRun(id: Long)

    @Query("DELETE FROM LOCATIONS WHERE ID = :id") fun delete(id: Long)
    @Query("DELETE FROM LOCATIONS WHERE LOGJOBID = :logjobId") fun deleteOfLogjob(logjobId: Long)

    /** A new run: sent positions go, the rest stay to be sent but no longer count in the stats. */
    @Transaction
    fun startNewRun(logjobId: Long) {
        deleteSynced(logjobId)
        clearCurrentRun(logjobId)
    }
    @Query("DELETE FROM LOCATIONS WHERE LOGJOBID = :logjobId AND SYNCED = 1") fun deleteSynced(logjobId: Long)
    @Query("UPDATE LOCATIONS SET CURRENTRUN = 0 WHERE LOGJOBID = :logjobId") fun clearCurrentRun(logjobId: Long)
}

@Dao
interface SyslogDao {
    @Insert fun insert(line: SyslogEntity): Long
    @Query("SELECT * FROM SYSLOG WHERE TIMESTAMP >= :min AND TIMESTAMP <= :max ORDER BY TIMESTAMP")
    fun between(min: Long, max: Long): List<SyslogEntity>
    /** Every line, oldest first, emitted again whenever the table changes. */
    @Query("SELECT * FROM SYSLOG ORDER BY ID") fun observeAll(): Flow<List<SyslogEntity>>
    /** Deletes all but the newest [keep] lines. */
    @Query("DELETE FROM SYSLOG WHERE ID <= (SELECT MAX(ID) FROM SYSLOG) - :keep") fun trim(keep: Int)
    @Query("DELETE FROM SYSLOG") fun deleteAll()
}

@Dao
interface PlaceDao {
    @Insert fun insert(place: PlaceEntity): Long
    @Update fun update(place: PlaceEntity): Int
    @Query("SELECT * FROM PLACES ORDER BY NAME COLLATE NOCASE, ID") fun all(): List<PlaceEntity>
    @Query("SELECT * FROM PLACES ORDER BY NAME COLLATE NOCASE, ID") fun watch(): Flow<List<PlaceEntity>>
    @Query("DELETE FROM PLACES WHERE ID = :id") fun delete(id: Long)
}
