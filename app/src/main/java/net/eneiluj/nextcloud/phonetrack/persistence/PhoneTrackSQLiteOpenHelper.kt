package net.eneiluj.nextcloud.phonetrack.persistence

import android.annotation.SuppressLint
import android.content.Context
import android.database.SQLException
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.model.SyncError
import net.eneiluj.nextcloud.phonetrack.persistence.room.LocationEntity
import net.eneiluj.nextcloud.phonetrack.persistence.room.LogjobEntity
import net.eneiluj.nextcloud.phonetrack.persistence.room.PhoneTrackDatabase
import net.eneiluj.nextcloud.phonetrack.persistence.room.PlaceEntity
import net.eneiluj.nextcloud.phonetrack.persistence.room.SessionEntity
import net.eneiluj.nextcloud.phonetrack.persistence.room.SyslogEntity
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.service.SmsStartedJobs
import net.eneiluj.nextcloud.phonetrack.util.CorrectingLocation
import net.eneiluj.nextcloud.phonetrack.util.JobPasswords
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil

/**
 * Adds, gets, updates and deletes log jobs, sessions, positions and Activity log lines. The data
 * is in a Room database ([PhoneTrackDatabase]); this class keeps the calls the rest of the app
 * makes. None of it may run on the main thread.
 */
class PhoneTrackSQLiteOpenHelper private constructor(context: Context, val database: PhoneTrackDatabase) {

    val context: Context = context.applicationContext
    private val userAgent = context.getString(R.string.app_name) + "/" + SupportUtil.getAppVersionName(context)
    val phonetrackServerSyncHelper: SessionServerSyncHelper = SessionServerSyncHelper.getInstance(this)

    // ---- sessions

    internal fun addSession(session: DBSession): Long = database.sessions().insert(toEntity(0, session))

    fun clearSessions() = database.sessions().deleteAll()

    fun getSession(id: Long): DBSession? = database.sessions().get(id)?.let(::toModel)

    val sessions: List<DBSession> get() = database.sessions().all().map(::toModel)

    val sessionsNotShared: List<DBSession> get() = database.sessions().notShared().map(::toModel)

    val sessionsPublic: List<DBSession> get() = database.sessions().publicOnes().map(::toModel)

    /** The sessions by their token. */
    val tokenMap: Map<String, DBSession> get() = sessions.associateBy { it.token }

    /** Updates a session with what the server has; returns how many rows changed. */
    internal fun updateSession(id: Long, remoteSession: DBSession): Int {
        val rows = database.sessions().update(toEntity(id, remoteSession))
        Log.d(TAG, "updateSession: #$id/${remoteSession.name} => $rows rows updated")
        return rows
    }

    internal fun deleteSession(id: Long) = database.sessions().delete(id)

    // ---- log jobs

    /** Adds a log job; its password is kept apart from the database ([JobPasswords]). */
    fun addLogjob(logjob: DBLogjob): Long = database.logjobs().insert(
        LogjobEntity(
            id = logjob.id.coerceAtLeast(0),
            title = logjob.title,
            url = logjob.url,
            deviceName = logjob.deviceName,
            minTime = logjob.minTime,
            minDistance = logjob.minDistance,
            minAccuracy = logjob.minAccuracy,
            keepGpsOn = logjob.keepGpsOnBetweenFixes,
            post = logjob.post,
            json = logjob.json,
            enabled = logjob.isEnabled,
            nbSync = logjob.nbSync,
            token = logjob.token,
            login = logjob.login,
            useSignificantMotion = logjob.useSignificantMotion,
            useSignificantMotionMixed = logjob.useSignificantMotionMixed,
            locationTimeout = logjob.locationRequestTimeout,
            skipPlaces = logjob.skipPlaces,
        ),
    ).also { JobPasswords.set(context, it, logjob.password) }

    fun getLogjob(id: Long): DBLogjob? = database.logjobs().get(id)?.let(::toModel)

    /** All log jobs, newest first. */
    val logjobs: List<DBLogjob> get() = database.logjobs().all().map(::toModel)

    /** The log jobs whose title, address or device name contain [query] (all of them if null), by title. */
    fun searchLogjobs(query: CharSequence?): List<DBLogjob> =
        (if (query == null) database.logjobs().allByTitle() else database.logjobs().search("%$query%")).map(::toModel)

    /** How many log jobs are off ("0") and on ("1"). */
    val enabledCount: Map<String, Int>
        get() = database.logjobs().enabledCounts().associate { (if (it.enabled) "1" else "0") to it.count }

    /** Starts a new run: the job's count goes back to 0 and its positions stop showing in its stats. */
    fun resetLogjobCurrentRun(ljId: Long) = database.runInTransaction {
        database.logjobs().setNbSync(ljId, 0)
        database.locations().startNewRun(ljId)
    }

    /** Turns a job on or off; one turned on starts a new run if [resetStats]. */
    fun toggleEnabled(logjob: DBLogjob, resetStats: Boolean) {
        logjob.isEnabled = !logjob.isEnabled
        database.logjobs().setEnabled(logjob.id, logjob.isEnabled)
        if (logjob.isEnabled) {
            if (resetStats) resetLogjobCurrentRun(logjob.id)
            val now = System.currentTimeMillis() / 1000
            setLastActivationSystemTimestamp(logjob.id, now)
            setLastActivationGpsTimestamp(logjob.id, now)
        } else {
            SmsStartedJobs.remove(context, logjob.id)
        }
    }

    /**
     * Saves a job's new settings; its state (on or off, counts, times, errors) stays. With a
     * null [newTitle] the settings stay as they are. Returns the job as saved, or [oldLogjob]
     * if it's no longer in the database.
     */
    fun updateLogjobAndSync(
        oldLogjob: DBLogjob, newTitle: String?, newToken: String?, newUrl: String?, newDevicename: String?,
        newPost: Boolean, newMinTime: Int, newMinDistance: Int, newMinAccuracy: Int, newKeepGpsOn: Boolean,
        newUseSignificantMotion: Boolean, newUseSignificantMotionMixed: Boolean, newLocationTimeout: Int,
        newLogin: String?, newPassword: String?, newJson: Boolean, newSkipPlaces: Boolean = oldLogjob.skipPlaces,
    ): DBLogjob {
        val job = if (newTitle == null) {
            oldLogjob
        } else {
            DBLogjob(
                oldLogjob.id, newTitle, newUrl.orEmpty(), newToken.orEmpty(), newDevicename.orEmpty(),
                newMinTime, newMinDistance, newMinAccuracy, newKeepGpsOn,
                newUseSignificantMotion, newUseSignificantMotionMixed, newLocationTimeout,
                newPost, oldLogjob.isEnabled, oldLogjob.nbSync, newLogin, newPassword, newJson, newSkipPlaces,
            )
        }
        val current = database.logjobs().get(job.id) ?: return oldLogjob
        val rows = database.logjobs().update(
            current.copy(
                title = job.title,
                url = job.url,
                deviceName = job.deviceName,
                minTime = job.minTime,
                minDistance = job.minDistance,
                minAccuracy = job.minAccuracy,
                keepGpsOn = job.keepGpsOnBetweenFixes,
                post = job.post,
                json = job.json,
                token = job.token,
                login = job.login,
                useSignificantMotion = job.useSignificantMotion,
                useSignificantMotionMixed = job.useSignificantMotionMixed,
                locationTimeout = job.locationRequestTimeout,
                skipPlaces = job.skipPlaces,
            ),
        )
        if (rows == 0) return oldLogjob
        JobPasswords.set(context, job.id, job.password)
        return job
    }

    /** Deletes a log job, its positions and its password. */
    fun deleteLogjob(id: Long) {
        database.runInTransaction {
            database.locations().deleteOfLogjob(id)
            database.logjobs().delete(id)
        }
        JobPasswords.set(context, id, null)
        SmsStartedJobs.remove(context, id)
    }

    fun incNbSync(logjob: DBLogjob) {
        logjob.nbSync++
        database.logjobs().setNbSync(logjob.id, logjob.nbSync)
    }

    fun getNbSync(logjobId: Long): Int = getLogjob(logjobId)?.nbSync ?: 0

    val nbTotalSync: Int get() = database.logjobs().totalNbSync()

    fun setLastLocTimestamp(ljId: Long, ts: Long) = database.logjobs().setLastLoc(ljId, ts)

    fun getLastLocTimestamp(ljId: Long): Long = database.logjobs().lastLoc(ljId)

    fun setLastActivationSystemTimestamp(ljId: Long, ts: Long) = database.logjobs().setLastActivationSystem(ljId, ts)

    fun getLastActivationSystemTimestamp(ljId: Long): Long = database.logjobs().lastActivationSystem(ljId)

    fun setLastActivationGpsTimestamp(ljId: Long, ts: Long) = database.logjobs().setLastActivationGps(ljId, ts)

    fun getLastActivationGpsTimestamp(ljId: Long): Long = database.logjobs().lastActivationGps(ljId)

    fun setLastSyncTimestamp(ljId: Long, ts: Long) = database.logjobs().setLastSync(ljId, ts)

    fun getLastSyncTimestamp(ljId: Long): Long = database.logjobs().lastSync(ljId)

    fun setLastSyncError(ljId: Long, ts: Long, message: String) = database.logjobs().setLastSyncError(ljId, ts, message)

    fun resetLastSyncError(ljId: Long) = setLastSyncError(ljId, 0, "")

    fun getLastSyncError(ljId: Long): SyncError =
        database.logjobs().lastSyncError(ljId)?.let { SyncError(it.time, it.text.orEmpty()) } ?: SyncError(0, "")

    private fun toModel(e: LogjobEntity) = DBLogjob(
        e.id, e.title.orEmpty(), e.url.orEmpty(), e.token.orEmpty(), e.deviceName.orEmpty(),
        e.minTime, e.minDistance, e.minAccuracy, e.keepGpsOn,
        e.useSignificantMotion, e.useSignificantMotionMixed, e.locationTimeout,
        e.post, e.enabled, e.nbSync, e.login, JobPasswords.get(context, e.id), e.json, e.skipPlaces,
    )

    // ---- private places

    /** The private places, by name. */
    val places: List<PrivatePlace> get() = database.places().all().map(::toModel)

    /** The private places as they change, by name. */
    fun watchPlaces(): Flow<List<PrivatePlace>> = database.places().watch().map { it.map(::toModel) }

    /** Adds a place (id 0) or changes one; returns its id. */
    fun savePlace(place: PrivatePlace): Long {
        val entity = PlaceEntity(place.id, place.name, place.lat, place.lon, place.radius, PrivatePlace.encode(place.outline))
        return if (place.id == 0L) database.places().insert(entity) else place.id.also { database.places().update(entity) }
    }

    fun deletePlace(id: Long) = database.places().delete(id)

    // ---- positions

    /** Saves a position this phone recorded for a job. */
    fun addLocation(ljId: Long, loc: CorrectingLocation, battery: Double) {
        if (LoggerService.DEBUG) Log.d(TAG, "[writeLocation from ljid, loc, battery]")
        val satellites = if (loc.provider == "gps") {
            loc.extras?.getInt("satellites", -1)?.takeIf { it != -1 }?.toLong()
        } else {
            null
        }
        database.locations().insert(
            LocationEntity(
                logjobId = ljId,
                lat = loc.latitude,
                lon = loc.longitude,
                time = loc.time / 1000,
                bearing = if (loc.hasBearing()) loc.bearing.toDouble() else null,
                altitude = if (loc.hasAltitude()) loc.altitude else null,
                speed = if (loc.hasSpeed()) loc.speed.toDouble() else null,
                accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
                satellites = satellites,
                userAgent = userAgent,
                synced = false,
                currentRun = true,
                battery = battery,
            ),
        )
        setLastLocTimestamp(ljId, loc.time / 1000)
    }

    /** Saves a position as it is (for restoring or copying one). */
    fun addLocation(dbLoc: DBLogjobLocation) {
        if (LoggerService.DEBUG) Log.d(TAG, "[writeLocation from dblocation]")
        database.locations().insert(
            LocationEntity(
                logjobId = dbLoc.logjobId,
                lat = dbLoc.lat,
                lon = dbLoc.lon,
                time = dbLoc.timestamp,
                bearing = dbLoc.bearing,
                altitude = dbLoc.altitude,
                speed = dbLoc.speed,
                accuracy = dbLoc.accuracy,
                satellites = dbLoc.satellites,
                userAgent = dbLoc.userAgent,
                synced = dbLoc.isSynced,
                currentRun = dbLoc.isCurrentRun,
                battery = dbLoc.battery,
            ),
        )
    }

    fun getLocationsOfLogjob(ljId: Long): List<DBLogjobLocation> = database.locations().ofLogjob(ljId).map(::toModel)

    /** A job's newest [limit] positions from [since] (seconds) on; if there are none, its newest one. */
    fun getNewestLocationsOfLogjob(ljId: Long, since: Long, limit: Int): List<DBLogjobLocation> =
        database.locations().newest(ljId, since, limit)
            .ifEmpty { database.locations().newest(ljId, Long.MIN_VALUE, 1) }
            .map(::toModel)

    fun getLocationsToSyncOfLogjob(ljId: Long): List<DBLogjobLocation> = database.locations().toSync(ljId).map(::toModel)

    fun getCurrentRunLocationsOfLogjob(ljId: Long): List<DBLogjobLocation> =
        database.locations().currentRun(ljId).map(::toModel)

    fun getLocation(id: Long): DBLogjobLocation? = database.locations().get(id)?.let(::toModel)

    fun getLogjobLocationCurrentRunCount(ljId: Long): Int = database.locations().currentRunCount(ljId)

    fun getLogjobLocationNotSyncedCount(ljId: Long): Int = database.locations().notSyncedCount(ljId)

    /** Positions of all jobs not sent yet. */
    val locationNotSyncedCount: Int get() = database.locations().notSyncedCount()

    /** How many positions are stored, of all jobs. */
    val locationCount: Int get() = database.locations().count()

    /** Deletes each job's sent positions but the newest [keep]; returns how many went. */
    fun trimSentLocations(keep: Int): Int = database.runInTransaction(
        Callable { logjobs.sumOf { database.locations().trimSent(it.id, keep) } },
    )

    /** Gives the space of what was deleted back to the phone. */
    fun compact() = try {
        database.openHelper.writableDatabase.execSQL("VACUUM")
    } catch (e: SQLException) {
        Log.w(TAG, "couldn't compact the database: $e") // in use, say: the space is used again anyway
    }

    /** Marks a position sent; one from an earlier run is deleted then. */
    fun setLocationSynced(id: Long) = database.locations().setSynced(id)

    // ---- Activity log

    fun addSyslog(level: String, tag: String, message: String): Long {
        // only now and then: it's a little over the limit in between
        if (syslogAdded.getAndIncrement() % SYSLOG_TRIM_EVERY == 0) database.syslog().trim(SYSLOG_LINES)
        // the Activity log screen observes the table (SyslogDao.observeAll), so no broadcast
        return database.syslog().insert(SyslogEntity(0, tag, message, level, System.currentTimeMillis() / 1000))
    }

    private val syslogAdded = AtomicInteger()

    /** The lines logged between the two times (seconds; null: no limit). */
    fun getSyslogs(tsMin: Int?, tsMax: Int?): List<SyslogEntity> =
        database.syslog().between(tsMin?.toLong() ?: Long.MIN_VALUE, tsMax?.toLong() ?: Long.MAX_VALUE)

    fun clearSyslog() {
        Log.d(TAG, "Clear syslog")
        database.syslog().deleteAll()
    }

    companion object {
        private const val TAG = "PhoneTrackSQLiteOpenHelper"

        /** How many lines the Activity log keeps, the newest ones. */
        const val SYSLOG_LINES = 10_000
        const val SYSLOG_TRIM_EVERY = 200

        // holds only the application context
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: PhoneTrackSQLiteOpenHelper? = null

        @Synchronized
        fun getInstance(context: Context): PhoneTrackSQLiteOpenHelper = instance ?: run {
            val app = context.applicationContext
            PhoneTrackSQLiteOpenHelper(app, PhoneTrackDatabase.build(app, PhoneTrackDatabase.NAME)).also { instance = it }
        }

        /** A helper over the given database. */
        @VisibleForTesting
        internal fun forTesting(context: Context, db: PhoneTrackDatabase) = PhoneTrackSQLiteOpenHelper(context, db)

        // ---- between the database's rows and the app's models

        private fun toEntity(id: Long, s: DBSession) =
            SessionEntity(id, s.name, s.nextURL, s.publicToken, s.isFromShare, s.isPublic, s.token)

        private fun toModel(e: SessionEntity) = DBSession(
            e.id, e.token.orEmpty(), e.name.orEmpty(), e.nextUrl.orEmpty(), e.publicToken, e.isFromShare, e.isPublic,
        )

        private fun toModel(e: PlaceEntity) = PrivatePlace(e.id, e.name, e.lat, e.lon, e.radius, PrivatePlace.decode(e.outline))

        private fun toModel(e: LocationEntity) = DBLogjobLocation(
            e.id, e.logjobId, e.lat, e.lon, e.time, e.bearing, e.altitude, e.speed, e.accuracy, e.satellites,
            e.battery, e.userAgent, e.synced, e.currentRun,
        )
    }
}
