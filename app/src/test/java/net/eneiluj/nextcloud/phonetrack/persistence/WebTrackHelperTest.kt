package net.eneiluj.nextcloud.phonetrack.persistence

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.FakeSharedPreferences
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.PinningTrustManager
import net.eneiluj.nextcloud.phonetrack.net.ServerException
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.URL

/** Position uploads against a local test server, and the custom-job URL helpers. */
class WebTrackHelperTest {

    private val position = mapOf(
        WebTrackHelper.PARAM_LAT to "49.25",
        WebTrackHelper.PARAM_LON to "-123.1",
        WebTrackHelper.PARAM_TIME to "1765000000",
        WebTrackHelper.PARAM_ALT to "70",
        WebTrackHelper.PARAM_ACCURACY to "5",
        WebTrackHelper.PARAM_SPEED to "0",
        WebTrackHelper.PARAM_BEARING to "180",
        WebTrackHelper.PARAM_SATELLITES to "9",
        WebTrackHelper.PARAM_BATTERY to "88",
        WebTrackHelper.PARAM_USERAGENT to "PhoneTrack/0.1.1 Pixel 6a",
    )

    private val server = MockWebServer()
    private lateinit var web: WebTrackHelper

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.start()
        val ca = HeldCertificate.Builder().certificateAuthority(0).build()
        val pins = TrustedCertificates(FakeSharedPreferences()).apply { trust("localhost", cert.certificate) }
        val system = HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build().trustManager
        val client = Http.build(PinningTrustManager(system, pins), AllowedHttpAddresses(FakeSharedPreferences()), "x")
        web = WebTrackHelper(client, "PhoneTrack/test", null)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun reply(body: String = """{"done":1}""", code: Int = 200) {
        server.enqueue(MockResponse.Builder().code(code).body(body).build())
    }

    private fun url(path: String) = server.url(path).toString()

    private inline fun expectFailure(block: () -> Unit): IOException {
        try {
            block()
        } catch (e: IOException) {
            return e
        }
        fail("should have failed")
        throw AssertionError()
    }

    // --- PhoneTrack

    @Test
    fun phoneTrackPositionIsSentAsFormFields() {
        reply()
        web.postPositionToPhoneTrack(URL(url("/index.php/apps/phonetrack/logPost/tok/dev")), position)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
        assertEquals("PhoneTrack/test", request.headers["User-Agent"])
        val body = request.body!!.utf8()
        assertTrue(body, body.contains("lat=49.25") && body.contains("useragent=PhoneTrack%2F0.1.1+Pixel+6a")) // form encoding, as before
    }

    @Test
    fun phoneTrackMustAnswerDone() {
        reply("""{"done":0}""")
        expectFailure { web.postPositionToPhoneTrack(URL(url("/p")), position) }
        reply("<html>not PhoneTrack</html>")
        val e = expectFailure { web.postPositionToPhoneTrack(URL(url("/p")), position) }
        assertEquals("Server response error", e.message)
    }

    @Test
    fun phoneTrackErrorStatusesFail() {
        reply(code = 401)
        assertEquals("Authorization failure: 401", expectFailure { web.postPositionToPhoneTrack(URL(url("/p")), position) }.message)
        reply(code = 500)
        assertEquals("HTTP error code: 500", expectFailure { web.postPositionToPhoneTrack(URL(url("/p")), position) }.message)
    }

    @Test
    fun severalPositionsAreSentAsJson() {
        reply()
        val params = JSONObject().put("points", JSONArray().put(JSONArray().put(49.25).put(-123.1)))
        web.postMultiplePositionsToPhoneTrack(URL(url("/m")), params)
        val request = server.takeRequest()
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertEquals("""{"points":[[49.25,-123.1]]}""", request.body!!.utf8())
    }

    @Test
    fun phoneTrackUrlsEncodeTheDeviceName() {
        val job = net.eneiluj.nextcloud.phonetrack.model.DBLogjob(
            1, "t", "https://cloud.example/", "tok", "my phone/1",
            60, 5, 50, false, false, false, 60, true, true, 0, null, null, false,
        )
        assertEquals("https://cloud.example/index.php/apps/phonetrack/logPost/tok/my%20phone-1", web.getUrlFromPhoneTrackLogjob(job).toString())
        assertEquals("https://cloud.example/index.php/apps/phonetrack/logPostMultiple/tok/my%20phone-1", web.getUrlMultipleFromPhoneTrackLogjob(job).toString())
    }

    // --- custom jobs

    @Test
    fun customGetFillsTheUrlAndSendsTheLogin() {
        reply("", code = 204)
        web.sendGETPositionToCustom(url("/log") + "?lat=%LAT&ua=%UA", position, "me", "secret")
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/log?lat=49.25&ua=PhoneTrack%2F0.1.1%20Pixel%206a", request.target)
        assertEquals("Basic bWU6c2VjcmV0", request.headers["Authorization"])
    }

    @Test
    fun customGetNeedsA2xxAnswer() {
        reply(code = 404)
        expectFailure { web.sendGETPositionToCustom(url("/log") + "?lat=%LAT", position, null, null) }
    }

    @Test
    fun customPostSplitsTheQueryIntoFormFields() {
        reply("stored")
        web.sendPOSTPositionToCustom(url("/log") + "?lat=%LAT&time=%TIMESTAMP", position, null, null, false)
        val request = server.takeRequest()
        assertEquals("/log", request.target)
        assertEquals("lat=49.25&time=1765000000", request.body!!.utf8())
        assertEquals(null, request.headers["Authorization"])
    }

    @Test
    fun customPostWithoutAQueryIsRefused() {
        assertEquals("Malformed POST URL", expectFailure { web.sendPOSTPositionToCustom(url("/log"), position, null, null, false) }.message)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun customJsonIsOwnTracksStyle() {
        reply("[]")
        val moving = position + (WebTrackHelper.PARAM_SPEED to "10")
        web.sendPOSTPositionToCustom(url("/owntracks"), moving, "me", "secret", true)
        val request = server.takeRequest()
        assertEquals("application/json; charset=UTF-8", request.headers["Content-Type"])
        val json = JSONObject(request.body!!.utf8())
        assertEquals("location", json.getString("_type"))
        assertEquals("49.25", json.get("lat")) // strings, as the app has always sent them
        assertEquals(1765000000, json.get("tst"))
        assertEquals(36, json.get("vel"))
        assertTrue(json.getString("tid").endsWith("(PhoneTrack/Android)"))
        assertFalse(WebTrackHelper.ownTracksJson(position).containsKey("vel")) // not moving
    }

    // --- URL helpers (review N3)

    @Test
    fun fillsAllPlaceholders() {
        val url = "https://h/x?lat=%LAT&lon=%LON&t=%TIMESTAMP&alt=%ALT&acc=%ACC&spd=%SPD&dir=%DIR&sat=%SAT&bat=%BATT"
        assertEquals("https://h/x?lat=49.25&lon=-123.1&t=1765000000&alt=70&acc=5&spd=0&dir=180&sat=9&bat=88",
            WebTrackHelper.fillPlaceholders(url, position, true))
    }

    @Test
    fun encodesValuesForGet() {
        assertEquals("https://h/x?ua=PhoneTrack%2F0.1.1%20Pixel%206a", WebTrackHelper.fillPlaceholders("https://h/x?ua=%UA", position, true))
    }

    @Test
    fun leavesValuesRawForPost() {
        // the POST path splits the query and encodes each field itself
        assertEquals("https://h/x?ua=PhoneTrack/0.1.1 Pixel 6a", WebTrackHelper.fillPlaceholders("https://h/x?ua=%UA", position, false))
    }

    @Test
    fun missingValueBecomesEmpty() {
        assertEquals("https://h/x?sat=", WebTrackHelper.fillPlaceholders("https://h/x?sat=%SAT", position - WebTrackHelper.PARAM_SATELLITES, true))
    }

    @Test
    fun encodeUrlComponentUsesPercent20AndEscapesReservedCharacters() {
        assertEquals("my%20phone%3F%23%25", WebTrackHelper.encodeUrlComponent("my phone?#%"))
    }
}
