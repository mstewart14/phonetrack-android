package net.eneiluj.nextcloud.phonetrack.model

/** A position: one this phone recorded, or one from the server. Time is in seconds. */
open class BasicLocation(
    var lat: Double,
    var lon: Double,
    var timestamp: Long,
    var bearing: Double?,
    var altitude: Double?,
    var speed: Double?,
    var accuracy: Double?,
    var satellites: Long?,
    var battery: Double?,
    var userAgent: String?,
) {
    override fun toString() =
        "#BasicLocation$lat, $lon, $timestamp, acc $accuracy, speed : $speed, sat : $satellites, " +
            "bea : $bearing, alt : $altitude, bat : $battery"
}

/** A position a log job recorded, as stored on the phone. */
class DBLogjobLocation(
    var id: Long,
    var logjobId: Long,
    lat: Double,
    lon: Double,
    timestamp: Long,
    bearing: Double?,
    altitude: Double?,
    speed: Double?,
    accuracy: Double?,
    satellites: Long?,
    battery: Double?,
    userAgent: String?,
    var isSynced: Boolean,
    var isCurrentRun: Boolean,
) : BasicLocation(lat, lon, timestamp, bearing, altitude, speed, accuracy, satellites, battery, userAgent) {
    override fun toString() = "#DBLogjobLocation $id/$logjobId ${super.toString()}"
}

/** A log job: where to send positions and how often. */
class DBLogjob(
    val id: Long,
    var title: String,
    var url: String,
    var token: String,
    var deviceName: String,
    val minTime: Int,
    val minDistance: Int,
    val minAccuracy: Int,
    var keepGpsOnBetweenFixes: Boolean,
    var useSignificantMotion: Boolean,
    var useSignificantMotionMixed: Boolean,
    var locationRequestTimeout: Int,
    var post: Boolean,
    var isEnabled: Boolean,
    var nbSync: Int,
    var login: String?,
    var password: String?,
    var json: Boolean,
    /** Leaves out positions in private places (Settings → Private places). */
    var skipPlaces: Boolean = true,
) {
    /** Logs to a PhoneTrack session (rather than to a custom address). */
    val isPhonetrack: Boolean
        get() = token.isNotEmpty() && deviceName.isNotEmpty() && url.isNotEmpty()

    /**
     * Fills in the server, session token and device name from a PhoneTrack logging address,
     * such as .../apps/phonetrack/logGet/token/device?lat=... or .../apps/phonetrack/log/osmand/token/device?...
     * Returns false, changing nothing, if it isn't one.
     */
    fun setAttrFromLoggingUrl(loggingUrl: String): Boolean {
        // as Java's split did, trailing empty parts don't count
        val parts = loggingUrl.split("/apps/phonetrack/").dropLastWhile { it.isEmpty() }
        if (parts.size != 2) return false
        val path = parts[1].split("/").dropLastWhile { it.isEmpty() }
        if (path.size <= 2) return false
        val (token, end) = if (path.size == 3) path[1] to path[2] else path[2] to path[3]
        title = "From PhoneTrack logging URL"
        deviceName = end.substringBefore('?')
        this.token = token
        url = parts[0].replace("index.php", "")
        return true
    }

    /** Without the address (which may hold a token), session token, login or password: it may be logged. */
    override fun toString() = "#DBLogjob$id/$title, $isEnabled, $deviceName"

    /** The job's settings, without addresses, names or credentials (for the Activity log). */
    fun toPrivateString() = """
        [Logjob $id]
        enabled: $isEnabled
        post: $post
        json: $json
        minAccuracy: $minAccuracy
        minDistance: $minDistance
        minTime: $minTime
        keepGpsOnBetweenFixes: $keepGpsOnBetweenFixes
        useSignificantMotion: $useSignificantMotion
        useSignificantMotionMixed: $useSignificantMotionMixed
        locationRequestTimeout: $locationRequestTimeout
        skipPlaces: $skipPlaces
    """.trimIndent() + "\n"
}

/** A PhoneTrack session on the account's server. */
class DBSession(
    var id: Long,
    var token: String,
    var name: String,
    var nextURL: String,
    var publicToken: String?,
    var isFromShare: Boolean,
    var isPublic: Boolean,
) {
    /** Without the tokens: it may be logged. */
    override fun toString() = "#$id/$name, $nextURL, $isFromShare"
}

/** When a job's last upload failed, and why (time 0: it didn't). */
data class SyncError(val timestamp: Long, val message: String)
