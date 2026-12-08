package net.eneiluj.nextcloud.phonetrack.persistence

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.PinningTrustManager
import net.eneiluj.nextcloud.phonetrack.net.ServerException
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClient
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder

/**
 * Sends positions: to PhoneTrack (one or many per request), to Nextcloud Maps, and to custom
 * addresses (GET, form POST or OwnTracks-style JSON). Every request goes through the shared
 * [Http] client, so the certificate check, the HTTPS-only rule and redirect checks apply.
 *
 * A position counts as sent only when the server answers as expected; anything else throws an
 * [IOException] (usually a [ServerException]) and the position stays queued.
 */
class WebTrackHelper(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val trust: PinningTrustManager?,
) {

    /** For the upload service. */
    constructor(context: Context) : this(
        Http.client(context),
        context.getString(R.string.app_name) + "/" + SupportUtil.getAppVersionName(context) + "; " + System.getProperty("http.agent"),
        PinningTrustManager.get(context),
    )

    /** Sends [request] and returns the reply's body if the server answered [accept]. */
    private fun send(request: Request, accept: (Int) -> Boolean = { it == 200 }): String {
        if (LoggerService.DEBUG) Log.d(TAG, "[${request.method} ${request.url}]")
        client.newCall(request.newBuilder().header("User-Agent", userAgent).build()).execute().use { response ->
            if (!accept(response.code)) throw ServerException.forStatus(response.code)
            val body = response.body.string()
            if (LoggerService.DEBUG) Log.d(TAG, "[response: $body]")
            return body
        }
    }

    private fun post(url: String, body: RequestBody, login: String?, password: String?): String =
        send(Request.Builder().url(url).post(body).withLogin(login, password).build())

    private fun Request.Builder.withLogin(login: String?, password: String?) = apply {
        if (login != null && password != null) header("Authorization", Credentials.basic(login, password))
    }

    /** PhoneTrack answers {"done": 1, ...} when it stored the position(s). */
    private fun expectDone(reply: String) {
        val done = try {
            JSON.parseToJsonElement(reply).jsonObject["done"]?.jsonPrimitive?.intOrNull
        } catch (e: Exception) {
            if (LoggerService.DEBUG) Log.d(TAG, "[unreadable reply: $e]")
            null
        }
        if (done != 1) throw ServerException.badReply()
    }

    @Throws(IOException::class)
    fun postPositionToMaps(client: PhoneTrackClient, params: Map<String, String>) {
        if (LoggerService.DEBUG) Log.d(TAG, "[postPositionToMaps]")
        val deviceId = try {
            client.mapsAddPoint(trust, params).deviceId
        } catch (e: Exception) {
            if (LoggerService.DEBUG) Log.d(TAG, "[postPositionToMaps failed: $e]")
            if (e is IOException && e !is ServerException) throw e // connection and certificate problems
            0
        }
        if (deviceId == 0) throw ServerException.badReply()
    }

    /** One position to PhoneTrack, as form fields. */
    @Throws(IOException::class)
    fun postPositionToPhoneTrack(url: URL, params: Map<String, String>) {
        expectDone(post(url.toString(), form(params), null, null))
    }

    /** Several positions to PhoneTrack in one request; [params] is built by the upload service. */
    @Throws(IOException::class)
    fun postMultiplePositionsToPhoneTrack(url: URL, params: JSONObject) {
        expectDone(post(url.toString(), params.toString().toRequestBody(JSON_TYPE), null, null))
    }

    /** A custom job's GET: the values go into the URL. Any 2xx answer means it arrived. */
    @Throws(IOException::class)
    fun sendGETPositionToCustom(urlStr: String, params: Map<String, String>, login: String?, password: String?) {
        val url = fillPlaceholders(urlStr, params, true)
        send(Request.Builder().url(url).withLogin(login, password).build()) { it in 200..299 }
    }

    /**
     * A custom job's POST: either OwnTracks-style JSON, or the URL template's query split into
     * form fields (the template must have exactly one "?").
     */
    @Throws(IOException::class)
    fun sendPOSTPositionToCustom(
        urlStr: String, params: Map<String, String>, login: String?, password: String?, sendJsonPayload: Boolean,
    ) {
        if (LoggerService.DEBUG) Log.d(TAG, "[SENDPOS $params]")
        if (sendJsonPayload) {
            post(urlStr, ownTracksJson(params).toString().toRequestBody(JSON_UTF8_TYPE), login, password)
            return
        }
        val filled = fillPlaceholders(urlStr, params, false)
        val parts = filled.split("?")
        if (parts.size != 2) {
            if (LoggerService.DEBUG) Log.d(TAG, "[POST URL ERROR $filled]")
            throw IOException(MALFORMED_POST_URL)
        }
        val fields = LinkedHashMap<String, String>()
        for (field in parts[1].split("&")) {
            val pair = field.split("=")
            if (pair.size == 2) fields[pair[0]] = pair[1]
        }
        post(parts[0], form(fields), login, password)
    }

    fun getUrlFromPhoneTrackLogjob(lj: DBLogjob): URL =
        URL(lj.url.replace(Regex("/+$"), "") + "/index.php/apps/phonetrack/logPost/" + lj.token + "/" +
            encodeUrlComponent(lj.deviceName.replace("/", "-")))

    fun getUrlMultipleFromPhoneTrackLogjob(lj: DBLogjob): URL =
        URL(lj.url.replace(Regex("/+$"), "") + "/index.php/apps/phonetrack/logPostMultiple/" + lj.token + "/" +
            encodeUrlComponent(lj.deviceName.replace("/", "-")))

    companion object {
        private const val TAG = "WebTrackHelper"
        private const val MALFORMED_POST_URL = "Malformed POST URL"
        private val JSON = kotlinx.serialization.json.Json
        private val JSON_TYPE = "application/json".toMediaType()
        private val JSON_UTF8_TYPE = "application/json; charset=UTF-8".toMediaType()

        const val PARAM_TIME = "timestamp"
        const val PARAM_LAT = "lat"
        const val PARAM_LON = "lon"
        const val PARAM_ALT = "alt"
        const val PARAM_SPEED = "speed"
        const val PARAM_BEARING = "bearing"
        const val PARAM_ACCURACY = "acc"
        const val PARAM_BATTERY = "bat"
        const val PARAM_SATELLITES = "sat"
        const val PARAM_USERAGENT = "useragent"

        private fun form(fields: Map<String, String>): RequestBody =
            FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()

        /**
         * The OwnTracks location format, as the app has always sent it: values as strings,
         * except the time (and the speed in km/h, when moving).
         */
        @JvmStatic
        fun ownTracksJson(params: Map<String, String>): JsonObject = buildJsonObject {
            put("_type", JsonPrimitive("location"))
            for ((key, param) in listOf("acc" to PARAM_ACCURACY, "alt" to PARAM_ALT, "batt" to PARAM_BATTERY, "lat" to PARAM_LAT, "lon" to PARAM_LON)) {
                params[param]?.let { put(key, JsonPrimitive(it)) }
            }
            put("tst", JsonPrimitive(params[PARAM_TIME]?.toInt()))
            val speed = params[PARAM_SPEED]
            if (!speed.isNullOrEmpty() && speed != "0") put("vel", JsonPrimitive((speed.toDouble() * 3.6).toInt()))
            put("tid", JsonPrimitive(Build.MODEL.orEmpty().replace(" ", "").replace("/", "") + " (PhoneTrack/Android)"))
        }

        /**
         * Replaces %LAT, %LON, ... in a custom job URL with the position's values.
         * Longer placeholders first, so that none is a prefix of another one already replaced.
         */
        @JvmStatic
        fun fillPlaceholders(urlStr: String, params: Map<String, String>, urlEncode: Boolean): String {
            val placeholders = listOf(
                "%TIMESTAMP" to PARAM_TIME, "%BATT" to PARAM_BATTERY, "%LAT" to PARAM_LAT,
                "%LON" to PARAM_LON, "%ALT" to PARAM_ALT, "%ACC" to PARAM_ACCURACY,
                "%SPD" to PARAM_SPEED, "%DIR" to PARAM_BEARING, "%SAT" to PARAM_SATELLITES,
                "%UA" to PARAM_USERAGENT,
            )
            var result = urlStr
            for ((placeholder, param) in placeholders) {
                val value = params[param].orEmpty()
                result = result.replace(placeholder, if (urlEncode) encodeUrlComponent(value) else value)
            }
            return result
        }

        @JvmStatic
        fun encodeUrlComponent(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
