package net.eneiluj.nextcloud.phonetrack.persistence.room

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// The tables and column names are those of the database before Room (version 19), so the
// migration only has to tighten types; see Migrations.

/** A PhoneTrack session on the account's server. */
@Entity(tableName = "SESSIONS")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "ID") val id: Long = 0,
    @ColumnInfo(name = "NAME") val name: String?,
    @ColumnInfo(name = "NEXTURL") val nextUrl: String?,
    @ColumnInfo(name = "PUBLICTOKEN") val publicToken: String?,
    @ColumnInfo(name = "ISFROMSHARE") val isFromShare: Boolean,
    @ColumnInfo(name = "ISPUBLIC") val isPublic: Boolean,
    @ColumnInfo(name = "TOKEN") val token: String?,
)

/** A log job: where to send positions, how often, and what it has done so far. */
@Entity(tableName = "LOGJOBS")
data class LogjobEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "ID") val id: Long = 0,
    @ColumnInfo(name = "TITLE") val title: String?,
    @ColumnInfo(name = "URL") val url: String?,
    @ColumnInfo(name = "DEVICENAME") val deviceName: String?,
    @ColumnInfo(name = "MINTIME") val minTime: Int,
    @ColumnInfo(name = "MINDISTANCE") val minDistance: Int,
    @ColumnInfo(name = "MINACCURACY") val minAccuracy: Int,
    @ColumnInfo(name = "KEEPGPSON") val keepGpsOn: Boolean,
    @ColumnInfo(name = "POST") val post: Boolean,
    @ColumnInfo(name = "JSON") val json: Boolean,
    @ColumnInfo(name = "ENABLED") val enabled: Boolean,
    @ColumnInfo(name = "NBSYNC") val nbSync: Int = 0,
    @ColumnInfo(name = "LASTSYNC") val lastSync: Long = 0,
    @ColumnInfo(name = "LASTLOC") val lastLoc: Long = 0,
    @ColumnInfo(name = "LASTACTIVATIONSYSTEM") val lastActivationSystem: Long = 0,
    @ColumnInfo(name = "LASTACTIVATIONGPS") val lastActivationGps: Long = 0,
    @ColumnInfo(name = "LASTSYNCERRTIME") val lastSyncErrorTime: Long = 0,
    @ColumnInfo(name = "LASTSYNCERR") val lastSyncError: String? = null,
    @ColumnInfo(name = "TOKEN") val token: String?,
    @ColumnInfo(name = "LOGIN") val login: String?,
    @ColumnInfo(name = "USESIGMOTION") val useSignificantMotion: Boolean,
    @ColumnInfo(name = "USESIGMOTIONMIXED") val useSignificantMotionMixed: Boolean,
    @ColumnInfo(name = "LOCTIMEOUT") val locationTimeout: Int,
    /** Drops positions inside a private place (version 22; on for jobs that were there before). */
    @ColumnInfo(name = "SKIPPLACES", defaultValue = "1") val skipPlaces: Boolean = true,
)

/** A position a log job recorded; SYNCED once sent, CURRENTRUN while it's shown in the job's stats. */
@Entity(tableName = "LOCATIONS", indices = [Index("LOGJOBID")])
data class LocationEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "ID") val id: Long = 0,
    @ColumnInfo(name = "LOGJOBID") val logjobId: Long,
    @ColumnInfo(name = "LAT") val lat: Double,
    @ColumnInfo(name = "LON") val lon: Double,
    @ColumnInfo(name = "TIME") val time: Long,
    @ColumnInfo(name = "BEARING") val bearing: Double?,
    @ColumnInfo(name = "ALTITUDE") val altitude: Double?,
    @ColumnInfo(name = "SPEED") val speed: Double?,
    @ColumnInfo(name = "ACCURACY") val accuracy: Double?,
    @ColumnInfo(name = "SATELLITES") val satellites: Long?,
    @ColumnInfo(name = "USERAGENT") val userAgent: String?,
    @ColumnInfo(name = "SYNCED") val synced: Boolean,
    @ColumnInfo(name = "CURRENTRUN") val currentRun: Boolean,
    @ColumnInfo(name = "BATTERY") val battery: Double?,
)

/** A private place, a circle or a drawn outline: positions in it are left out of the history. */
@Entity(tableName = "PLACES")
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "ID") val id: Long = 0,
    @ColumnInfo(name = "NAME") val name: String,
    @ColumnInfo(name = "LAT") val lat: Double,
    @ColumnInfo(name = "LON") val lon: Double,
    @ColumnInfo(name = "RADIUS") val radius: Int,
    /** The corners of a drawn outline, "lat,lon;…" (version 23); null for a circle. */
    @ColumnInfo(name = "OUTLINE") val outline: String? = null,
)

/** A line of the app's own log (Settings → System log). */
@Entity(tableName = "SYSLOG")
data class SyslogEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "ID") val id: Long = 0,
    @ColumnInfo(name = "TAG") val tag: String?,
    @ColumnInfo(name = "MESSAGE") val message: String?,
    @ColumnInfo(name = "LEVEL") val level: String?,
    @ColumnInfo(name = "TIMESTAMP") val timestamp: Long,
)
