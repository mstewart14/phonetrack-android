package net.eneiluj.nextcloud.phonetrack.android.jobedit

import android.webkit.URLUtil
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob

/** The three kinds of log job, which share most of their editor. */
enum class JobKind {
    /** Logs to a PhoneTrack session: server address, session token and device name. */
    PHONETRACK,
    /** Logs to any address, with placeholders in the URL; optional POST, JSON and login. */
    CUSTOM,
    /** Logs to Nextcloud Maps on the account's server: no address of its own. */
    MAPS,
}

/** A field that can be wrong, so the editor can mark it. */
enum class JobField { TITLE, URL, TOKEN, DEVICE_NAME, MIN_TIME, MIN_DISTANCE, MIN_ACCURACY, TIMEOUT }

/** A ready-made set of logging values, from the editor's presets list or menu. */
enum class Preset { BIKE, BIKE_LIGHT, WALK, WALK_LIGHT, DRIVE, DRIVE_LIGHT, BATTERY, PRECISION }

/**
 * What the job editor shows, as plain values: numbers are kept as the text typed, so a
 * half-typed or empty field is just invalid. Validation, presets and what gets saved live
 * here, away from the screen, so they can be tested.
 */
data class JobForm(
    val kind: JobKind,
    val title: String = "",
    val url: String = "",
    val token: String = "",
    val deviceName: String = "",
    val post: Boolean = false,
    val json: Boolean = false,
    val login: String = "",
    val password: String = "",
    val minTime: String = "60",
    val minDistance: String = "5",
    val minAccuracy: String = "50",
    val keepGpsOn: Boolean = false,
    val sigMotion: Boolean = false,
    /** With significant motion: also log at the minimum time interval. */
    val sigMotionInterval: Boolean = true,
    /** With significant motion and the interval: log on whichever comes first. */
    val sigMotionMixed: Boolean = false,
    val timeout: String = "59",
    val allowHttp: Boolean = false,
    /** Leaves out positions in private places. */
    val skipPlaces: Boolean = true,
) {
    val hasUrl get() = kind != JobKind.MAPS

    // which rows show: significant motion replaces "keep GPS on", and decides whether the
    // minimum time applies (as before)
    val showMinTime get() = !sigMotion || sigMotionInterval
    val showSigMotionInterval get() = sigMotion && !(sigMotionInterval && sigMotionMixed)
    val showSigMotionMixed get() = sigMotion && sigMotionInterval
    val showKeepGpsOn get() = !sigMotion
    val minTimeIsMixed get() = sigMotion && sigMotionInterval && sigMotionMixed
    val minTimeLowest get() = if (sigMotion) 30 else 1

    /** The fields that are wrong now; empty means the job can be saved. */
    fun invalidFields(): Set<JobField> = buildSet {
        if (title.isEmpty()) add(JobField.TITLE)
        if (hasUrl && (url.isEmpty() || !URLUtil.isValidUrl(url))) add(JobField.URL)
        if (kind == JobKind.PHONETRACK) {
            if (token.isEmpty()) add(JobField.TOKEN)
            if (deviceName.isEmpty()) add(JobField.DEVICE_NAME)
        }
        val time = number(minTime)
        if (if (sigMotion) sigMotionInterval && time < 30 else time < 1) add(JobField.MIN_TIME)
        if (number(minDistance) < 0) add(JobField.MIN_DISTANCE)
        if (number(minAccuracy) < 1) add(JobField.MIN_ACCURACY)
        val timeout = timeoutValue()
        if (timeout < 0 || timeout >= time) add(JobField.TIMEOUT)
    }

    val isValid get() = invalidFields().isEmpty()

    fun withPreset(preset: Preset, sigMotionSupported: Boolean): JobForm = when (preset) {
        Preset.BIKE -> copy(sigMotion = false, minDistance = "3", minTime = "5", minAccuracy = "30", keepGpsOn = false, timeout = "0")
        Preset.WALK -> copy(sigMotion = false, minDistance = "3", minTime = "10", minAccuracy = "20", keepGpsOn = false, timeout = "0")
        Preset.DRIVE -> copy(
            sigMotion = sigMotionSupported,
            sigMotionInterval = if (sigMotionSupported) true else sigMotionInterval,
            sigMotionMixed = if (sigMotionSupported) false else sigMotionMixed,
            minDistance = "50", minTime = "60", minAccuracy = "50", keepGpsOn = false, timeout = "0",
        )
        // the light versions sleep until the phone moves (where the sensor exists) and give
        // up on a fix after the time-out, so a weak signal can't keep GPS and Wi-Fi scanning
        Preset.BIKE_LIGHT -> light(sigMotionSupported, minDistance = "10", minTime = "30", minAccuracy = "30", timeout = "20")
        Preset.WALK_LIGHT -> light(sigMotionSupported, minDistance = "5", minTime = "30", minAccuracy = "30", timeout = "20")
        Preset.DRIVE_LIGHT -> light(sigMotionSupported, minDistance = "50", minTime = "60", minAccuracy = "50", timeout = "45")
        Preset.BATTERY -> copy(
            sigMotion = true, sigMotionInterval = true, sigMotionMixed = false,
            minDistance = "20", minTime = "300", minAccuracy = "100", keepGpsOn = false, timeout = "60",
        )
        Preset.PRECISION -> copy(sigMotion = false, minDistance = "1", minTime = "3", minAccuracy = "20", keepGpsOn = true, timeout = "0")
    }

    private fun light(sigMotionSupported: Boolean, minDistance: String, minTime: String, minAccuracy: String, timeout: String) = copy(
        sigMotion = sigMotionSupported,
        sigMotionInterval = if (sigMotionSupported) true else sigMotionInterval,
        sigMotionMixed = if (sigMotionSupported) false else sigMotionMixed,
        minDistance = minDistance, minTime = minTime, minAccuracy = minAccuracy, keepGpsOn = false, timeout = timeout,
    )

    /** The values stored for the job, as the old editors stored them. */
    fun saved(): Saved {
        val useInterval = !sigMotion || sigMotionInterval
        return Saved(
            title = title,
            url = if (hasUrl) url else "",
            token = if (kind == JobKind.PHONETRACK) token else "",
            deviceName = if (kind == JobKind.PHONETRACK) deviceName else "",
            post = kind == JobKind.CUSTOM && post,
            json = kind == JobKind.CUSTOM && json,
            login = if (kind == JobKind.CUSTOM) login.ifEmpty { null } else null,
            password = if (kind == JobKind.CUSTOM) password.ifEmpty { null } else null,
            // zero means "no interval": significant motion alone
            minTime = if (useInterval) number(minTime) else 0,
            minDistance = number(minDistance),
            minAccuracy = number(minAccuracy),
            keepGpsOn = !sigMotion && keepGpsOn,
            sigMotion = sigMotion,
            sigMotionMixed = sigMotionMixed,
            timeout = timeoutValue(),
            skipPlaces = skipPlaces,
        )
    }

    /** True if saving would change [job]. */
    fun differsFrom(job: DBLogjob): Boolean {
        val s = saved()
        return job.title != s.title || job.url != s.url || job.token != s.token || job.deviceName != s.deviceName ||
            job.post != s.post || job.json != s.json || job.login != s.login || job.password != s.password ||
            job.minTime != s.minTime || job.minDistance != s.minDistance || job.minAccuracy != s.minAccuracy ||
            job.keepGpsOnBetweenFixes != s.keepGpsOn || job.useSignificantMotion != s.sigMotion ||
            job.useSignificantMotionMixed != s.sigMotionMixed || job.locationRequestTimeout != s.timeout ||
            job.skipPlaces != s.skipPlaces
    }

    // a timeout that isn't a number counted as 60 in the old editor
    private fun timeoutValue() = timeout.toIntOrNull() ?: 60

    data class Saved(
        val title: String, val url: String, val token: String, val deviceName: String,
        val post: Boolean, val json: Boolean, val login: String?, val password: String?,
        val minTime: Int, val minDistance: Int, val minAccuracy: Int,
        val keepGpsOn: Boolean, val sigMotion: Boolean, val sigMotionMixed: Boolean, val timeout: Int,
        val skipPlaces: Boolean = true,
    ) {
        fun toLogjob(id: Long = 0) = DBLogjob(
            id, title, url, token, deviceName, minTime, minDistance, minAccuracy, keepGpsOn,
            sigMotion, sigMotionMixed, timeout, post, false, 0, login, password, json, skipPlaces,
        )
    }

    companion object {
        /** A number field's value; empty or not a number is -1, which every check rejects. */
        fun number(text: String): Int = text.trim().toIntOrNull() ?: -1

        fun from(kind: JobKind, job: DBLogjob, sigMotionSupported: Boolean) = JobForm(
            kind = kind,
            title = job.title.orEmpty(),
            url = job.url.orEmpty(),
            token = job.token.orEmpty(),
            deviceName = job.deviceName.orEmpty(),
            post = job.post,
            json = job.json,
            login = job.login.orEmpty(),
            password = job.password.orEmpty(),
            minTime = job.minTime.toString(),
            minDistance = job.minDistance.toString(),
            minAccuracy = job.minAccuracy.toString(),
            keepGpsOn = job.keepGpsOnBetweenFixes,
            sigMotion = sigMotionSupported && job.useSignificantMotion,
            sigMotionInterval = !sigMotionSupported || !job.useSignificantMotion || job.minTime > 0,
            sigMotionMixed = sigMotionSupported && job.useSignificantMotionMixed,
            timeout = job.locationRequestTimeout.toString(),
            skipPlaces = job.skipPlaces,
        )
    }
}

/** A PhoneTrack logging address split into what the editor needs. */
data class PhoneTrackLoggingUrl(val serverUrl: String, val token: String, val deviceName: String) {
    companion object {
        /**
         * Reads `…/apps/phonetrack/logGet/TOKEN/DEVICE?…` or
         * `…/apps/phonetrack/log/osmand/TOKEN/DEVICE?…`; null if [url] is neither.
         */
        fun parse(url: String): PhoneTrackLoggingUrl? {
            val parts = url.trim().split("/apps/phonetrack/")
            if (parts.size != 2) return null
            val server = parts[0].replace("index.php", "")
            val path = parts[1].split("/")
            if (path.size <= 2) return null
            val (token, end) = if (path.size == 3) path[1] to path[2] else path[2] to path[3]
            return PhoneTrackLoggingUrl(server, token, end.substringBefore('?'))
        }
    }
}
