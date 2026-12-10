package net.eneiluj.nextcloud.phonetrack.util

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import org.json.JSONException

/** A PhoneTrack session as the server lists it. */
data class RemoteSession(
    val name: String,
    val token: String,
    val publicToken: String,
    val isPublic: Boolean,
    /** Shared with this user by someone else (the server sends fewer fields for those). */
    val isFromShare: Boolean,
) {
    /** [url]: the account's server address, which the session is stored with. */
    fun toDBSession(url: String) = DBSession(0, token, name, url, publicToken, isFromShare, isPublic)
}

/** A session's positions per device, and each device's colour (null: none set). */
data class SessionPositions(
    val locations: Map<String, List<BasicLocation>>,
    val colors: Map<String, String?>,
)

/**
 * Reads the server's replies into typed values. Anything that can't be read throws
 * [JSONException], which the sync code reports as a reply problem rather than a connection one.
 */
object ServerReplies {

    // unknown fields are ignored; numbers may arrive quoted ("49.25"), as PHP sometimes sends them
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Serializable
    private data class Point(
        val lat: Double,
        val lon: Double,
        val timestamp: Long,
        val bearing: Double? = null,
        val altitude: Double? = null,
        val speed: Double? = null,
        val accuracy: Double? = null,
        val satellites: Long? = null,
        val batterylevel: Double? = null,
        val useragent: String? = null,
    )

    @Serializable
    private data class Device(val color: String? = null, val points: List<Point> = emptyList())

    @Serializable
    private data class Done(val done: Int = 0, val token: String? = null, val sharetoken: String? = null, val code: Int? = null)

    @Serializable
    private data class MapsPoint(val deviceId: Int = 0)

    private inline fun <T> read(text: String, block: (JsonElement) -> T): T = try {
        block(json.parseToJsonElement(text))
    } catch (e: JSONException) {
        throw e
    } catch (e: Exception) { // SerializationException, IllegalArgumentException, ...
        throw JSONException("Unreadable server reply: ${e.message}").apply { initCause(e) }
    }

    /** getsessions: an array of [name, token, publicToken, ?, isPublic, ...] arrays. */
    @JvmStatic
    fun sessions(text: String): List<RemoteSession> = read(text) { root ->
        root.jsonArray.map { element ->
            val fields = element.jsonArray
            if (fields.size <= 1) RemoteSession("", "", "", isPublic = true, isFromShare = false)
            else RemoteSession(
                name = fields.string(0),
                token = fields.string(1),
                publicToken = fields.string(2),
                isPublic = fields[4].jsonPrimitive.content.toInt() != 0,
                isFromShare = fields.size <= 6,
            )
        }
    }

    private fun JsonArray.string(i: Int) = this[i].jsonPrimitive.content

    private fun JsonElement.field(i: Int): JsonElement? = (this as? JsonArray)?.getOrNull(i)

    private fun JsonElement.text(i: Int): String? = (field(i) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    /**
     * getsessions: the id of the device called [deviceName] in the session [sessionToken], or
     * null if it isn't there. Each session lists its devices at index 3 as [id, name, alias, color, ...].
     */
    @JvmStatic
    fun deviceId(text: String, sessionToken: String, deviceName: String): Long? = read(text) { root ->
        val session = root.jsonArray.firstOrNull { it.text(1) == sessionToken } ?: return@read null
        val devices = session.field(3) as? JsonArray ?: return@read null
        devices.firstOrNull { it.text(1) == deviceName }?.text(0)?.toLongOrNull()
    }

    /** setDeviceColor: 1 when saved, 2 when the session isn't the user's, 3 when there's no such device. */
    @JvmStatic
    fun colorDone(text: String): Int = read(text) { json.decodeFromJsonElement<Done>(it).done }

    /** getuserpositions: {token: {device: {color, points: [...]}}}; [] when there are none. */
    @JvmStatic
    fun sessionPositions(text: String, sessionToken: String): SessionPositions = read(text) { root ->
        val devices = root.jsonObject[sessionToken] as? JsonObject
            ?: return@read SessionPositions(emptyMap(), emptyMap())
        val locations = LinkedHashMap<String, List<BasicLocation>>()
        val colors = LinkedHashMap<String, String?>()
        for ((name, element) in devices) {
            val device = json.decodeFromJsonElement<Device>(element)
            colors[name] = device.color
            if (device.points.isNotEmpty()) {
                locations[name] = device.points.map {
                    BasicLocation(it.lat, it.lon, it.timestamp, it.bearing, it.altitude, it.speed,
                        it.accuracy, it.satellites, it.batterylevel, it.useragent)
                }
            }
        }
        SessionPositions(locations, colors)
    }

    /** sharedevice: the public share token, or null if the server didn't share it. */
    @JvmStatic
    fun shareToken(text: String): String? = read(text) { root ->
        val reply = json.decodeFromJsonElement<Done>(root)
        if (reply.done == 1 && reply.code != null) reply.sharetoken else null
    }

    /** createsession: the new session's token, or null. Throws if the name is already used. */
    @JvmStatic
    @Throws(JSONException::class, Exception::class)
    fun createdSession(text: String): String? {
        val reply = read(text) { json.decodeFromJsonElement<Done>(it) }
        if (reply.token == null) return null
        return when (reply.done) {
            1 -> reply.token
            2 -> throw Exception("Session already exists")
            else -> null
        }
    }

    /** Nextcloud Maps' add point: the device's id, or 0. */
    @JvmStatic
    fun mapsDeviceId(text: String): Int = read(text) { json.decodeFromJsonElement<MapsPoint>(it).deviceId }

    /**
     * The theming colour from the capabilities (asked for as JSON; older XML replies are still
     * read), or null.
     */
    @JvmStatic
    fun themeColor(text: String): String? {
        val trimmed = text.trimStart()
        if (trimmed.startsWith("<")) {
            return Regex("<color>([^<]*)</color>").find(trimmed)?.groupValues?.get(1)
        }
        return read(text) { root ->
            ((((root.jsonObject["ocs"] as? JsonObject)?.get("data") as? JsonObject)
                ?.get("capabilities") as? JsonObject)
                ?.get("theming") as? JsonObject)
                ?.get("color")?.jsonPrimitive?.contentOrNull
        }
    }

    /** PhoneTrack's {"done": 1} replies. */
    @JvmStatic
    fun isDone(text: String): Boolean = try {
        json.parseToJsonElement(text).jsonObject["done"]?.jsonPrimitive?.intOrNull == 1
    } catch (e: Exception) {
        false
    }
}
