package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.annotation.WorkerThread
import com.nextcloud.android.sso.QueryParam
import com.nextcloud.android.sso.aidl.NextcloudRequest
import com.nextcloud.android.sso.api.NextcloudAPI
import com.nextcloud.android.sso.exceptions.TokenMismatchException
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.ServerException
import net.eneiluj.nextcloud.phonetrack.persistence.WebTrackHelper
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder

/**
 * The Nextcloud account's server: PhoneTrack sessions, Nextcloud Maps and the account's colour
 * and avatar. With a Nextcloud Files (SSO) account, requests go through [nextcloudAPI];
 * otherwise through the shared [Http] client with the user name and password.
 *
 * Methods throw [IOException] for connection problems and error statuses, [JSONException] for
 * replies that can't be read, and [TokenMismatchException] when the SSO account must be chosen again.
 */
@WorkerThread
class PhoneTrackClient(
    /** The server's base address, ending with "/" (empty with SSO). */
    private val url: String,
    private val username: String,
    private val password: String,
    private val nextcloudAPI: NextcloudAPI?,
    private val http: OkHttpClient,
    private val userAgent: String,
) {

    constructor(url: String, username: String, password: String, nextcloudAPI: NextcloudAPI?, context: Context) :
        this(url, username, password, nextcloudAPI, Http.client(context), "phonetrack-android/" + SupportUtil.getAppVersionName(context))

    /** The sessions haven't changed since the ETag sent. */
    class NotModifiedException : IOException("Not modified")

    /** [etag] and [lastModified] are to be saved only once the sessions have been stored. */
    data class Sessions(val sessions: List<RemoteSession>, val etag: String?, val lastModified: Long)

    private class Reply(val body: ByteArray, val etag: String? = null, val lastModified: Long = 0) {
        val text get() = String(body, Charsets.UTF_8)
    }

    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun mapsAddPoint(params: Map<String, String>): Int {
        val fields = linkedMapOf(
            "lat" to params[WebTrackHelper.PARAM_LAT],
            "lng" to params[WebTrackHelper.PARAM_LON],
            "timestamp" to params[WebTrackHelper.PARAM_TIME],
            "user_agent" to Build.MODEL.orEmpty().replace(" ", "").replace("/", "") + " (PhoneTrack/Android)",
            "altitude" to params[WebTrackHelper.PARAM_ALT],
            "battery" to params[WebTrackHelper.PARAM_BATTERY],
            "accuracy" to params[WebTrackHelper.PARAM_ACCURACY],
        )
        val target = "/index.php/apps/maps/api/1.0/devices"
        val reply = if (nextcloudAPI != null) {
            sso(target, "POST", fields.map { (k, v) -> QueryParam(k, v) })
        } else {
            // JSON body; absent values are left out, as org.json did
            val body = kotlinx.serialization.json.JsonObject(
                fields.filterValues { it != null }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }
            ).toString()
            request(target, "POST", body)
        }
        return ServerReplies.mapsDeviceId(reply.text)
    }

    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun getSessions(lastModified: Long, lastETag: String?): Sessions {
        val target = "/index.php/apps/phonetrack/api/getsessions"
        val reply = if (nextcloudAPI != null) sso(target, "GET") else request(target, etag = lastETag)
        return Sessions(ServerReplies.sessions(reply.text), reply.etag, reply.lastModified)
    }

    /** The server's theming colour, or null. */
    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun getColor(): String? {
        val target = "/ocs/v2.php/cloud/capabilities"
        val reply = if (nextcloudAPI != null) sso(target, "GET", listOf(QueryParam("format", "json")))
        else request("$target?format=json", ocs = true)
        return ServerReplies.themeColor(reply.text)
    }

    /** The account's (or [otherUserName]'s) avatar as a base64 PNG, or "" with SSO if it failed. */
    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun getAvatar(otherUserName: String?): String {
        val target = "/index.php/avatar/" + (otherUserName ?: username) + "/45"
        if (nextcloudAPI != null) {
            return try {
                toPngBase64(sso(target, "GET").body)
            } catch (e: TokenMismatchException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "SSO avatar request failed: $e")
                ""
            }
        }
        return toPngBase64(request(target).body)
    }

    /** The device's public share token, or null. */
    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun shareDevice(token: String, deviceName: String): String? {
        val target = "/index.php/apps/phonetrack/api/sharedevice/" + enc(token) + "/" + enc(deviceName)
        return ServerReplies.shareToken(get(target).text)
    }

    /** The new session's token, or null. Throws if a session with that name exists. */
    @Throws(Exception::class)
    fun createSession(sessionName: String): String? =
        ServerReplies.createdSession(get("/index.php/apps/phonetrack/api/createsession/" + enc(sessionName)).text)

    @Throws(IOException::class, JSONException::class, TokenMismatchException::class)
    fun getSessionPositions(session: DBSession, limit: Long?, tsmin: Long?): SessionPositions {
        val query = listOfNotNull(limit?.let { "limit=$it" }, tsmin?.let { "tsmin=$it" }).joinToString("&")
        val target = "/index.php/apps/phonetrack/api/getuserpositions/" + enc(session.token) +
            if (query.isEmpty()) "" else "?$query"
        return ServerReplies.sessionPositions(get(target).text, session.token)
    }

    private fun get(target: String): Reply = if (nextcloudAPI != null) sso(target, "GET") else request(target)

    /** With the password: through the shared client. */
    private fun request(target: String, method: String = "GET", jsonBody: String? = null, etag: String? = null, ocs: Boolean = false): Reply {
        val address = url + target.removePrefix("/")
        Log.d(TAG, "$method $address")
        val request = Request.Builder().url(address)
            .header("Authorization", Credentials.basic(username, password))
            .header("User-Agent", userAgent)
            .apply {
                if (jsonBody != null) method(method, jsonBody.toRequestBody(JSON_TYPE)) else method(method, null)
                if (etag != null && method == "GET") header("If-None-Match", etag)
                if (ocs) header("OCS-APIRequest", "true")
            }
            .build()
        http.newCall(request).execute().use { response ->
            Log.d(TAG, "HTTP response code: ${response.code}")
            if (response.code == 304) throw NotModifiedException()
            if (!response.isSuccessful) throw ServerException.forStatus(response.code)
            val lastModified = (response.headers.getDate("Last-Modified")?.time ?: 0) / 1000
            return Reply(response.body.bytes(), response.header("ETag"), lastModified)
        }
    }

    /** With a Nextcloud Files account: through the sign-in library. */
    private fun sso(target: String, method: String, params: Collection<QueryParam>? = null): Reply {
        val request = NextcloudRequest.Builder().setMethod(method).setUrl(target)
            .apply { if (params != null) setParameter(params) }
            .build()
        try {
            nextcloudAPI!!.performNetworkRequestV2(request).body.use { body: InputStream ->
                val bytes = body.readBytes()
                if (LoggerService.DEBUG) Log.d(TAG, "SSO response: ${bytes.size} bytes")
                return Reply(bytes)
            }
        } catch (e: TokenMismatchException) {
            Log.d(TAG, "SSO token mismatch: $e")
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            // the library reports server errors this way; an empty reply then reads as unreadable,
            // as it always has
            Log.d(TAG, "SSO server request error $e")
            return Reply(ByteArray(0))
        }
    }

    private fun toPngBase64(image: ByteArray): String {
        val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size) ?: throw ServerException.badReply()
        val png = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)
        return Base64.encodeToString(png.toByteArray(), Base64.DEFAULT)
    }

    companion object {
        private const val TAG = "PhoneTrackClient"
        private val JSON_TYPE = "application/json".toMediaType()

        private fun enc(value: String) = URLEncoder.encode(value, "utf-8")
    }
}
