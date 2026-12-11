package net.eneiluj.nextcloud.phonetrack.util

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.FakeSharedPreferences
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.PinningTrustManager
import net.eneiluj.nextcloud.phonetrack.net.ServerException
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.persistence.WebTrackHelper
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The Nextcloud client with a password account, against a local HTTPS test server. */
class PhoneTrackClientTest {

    private val server = MockWebServer()
    private lateinit var client: PhoneTrackClient

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.start()
        val ca = HeldCertificate.Builder().certificateAuthority(0).build()
        val pins = TrustedCertificates(FakeSharedPreferences()).apply { trust("localhost", cert.certificate) }
        val system = HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build().trustManager
        val http = Http.build(PinningTrustManager(system, pins), AllowedHttpAddresses(FakeSharedPreferences()), "x")
        client = PhoneTrackClient(server.url("/nc/").toString(), "ann", "pw", null, http, "phonetrack-android/test")
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun reply(body: String, code: Int = 200, vararg headers: Pair<String, String>) {
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { setHeader(it.first, it.second) } }.build())
    }

    @Test
    fun sessionsWithEtagAndLastModified() {
        reply("""[["Family","tok1","pub1",null,1,"x","y"]]""", 200,
            "ETag" to "\"v2\"", "Last-Modified" to "Mon, 07 Dec 2026 10:00:00 GMT")
        val result = client.getSessions(0, "\"v1\"")
        assertEquals("Family", result.sessions.single().name)
        assertEquals("\"v2\"", result.etag)
        assertEquals(1796637600L, result.lastModified)
        val request = server.takeRequest()
        assertEquals("/nc/index.php/apps/phonetrack/api/getsessions", request.target)
        assertEquals("\"v1\"", request.headers["If-None-Match"])
        assertEquals("Basic YW5uOnB3", request.headers["Authorization"])
        assertEquals("phonetrack-android/test", request.headers["User-Agent"])
    }

    @Test
    fun unchangedSessions() {
        reply("", 304)
        try {
            client.getSessions(0, "\"v1\"")
            fail("304 means nothing to do")
        } catch (e: PhoneTrackClient.NotModifiedException) {
        }
    }

    @Test
    fun appPasswordIsDeletedWithItsOwnLogin() {
        reply("{}")
        client.deleteAppPassword()
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/nc/ocs/v2.php/core/apppassword", request.target)
        assertEquals(okhttp3.Credentials.basic("ann", "pw"), request.headers["Authorization"])
        assertEquals("true", request.headers["OCS-APIRequest"])
    }

    @Test
    fun loggedAddressesHoldNoTokens() {
        assertEquals("/index.php/apps/phonetrack/api/getuserpositions/***", PhoneTrackClient.forLog("/index.php/apps/phonetrack/api/getuserpositions/tok?limit=5"))
        assertEquals("/index.php/apps/phonetrack/api/sharedevice/***", PhoneTrackClient.forLog("/index.php/apps/phonetrack/api/sharedevice/tok/phone"))
        assertEquals("/index.php/apps/phonetrack/api/getsessions", PhoneTrackClient.forLog("/index.php/apps/phonetrack/api/getsessions"))
    }

    @Test
    fun errorStatusesAreServerErrors() {
        reply("", 401)
        try {
            client.getSessions(0, null)
            fail()
        } catch (e: ServerException) {
            assertEquals(401, e.code)
        }
    }

    @Test
    fun colorAsksForJson() {
        reply("""{"ocs":{"data":{"capabilities":{"theming":{"color":"#0082c9"}}}}}""")
        assertEquals("#0082c9", client.getColor())
        val request = server.takeRequest()
        assertEquals("/nc/ocs/v2.php/cloud/capabilities?format=json", request.target)
        assertEquals("true", request.headers["OCS-APIRequest"])
    }

    @Test
    fun deviceColourIsSetByTheDevicesIdWithoutACsrfToken() {
        reply("""[["Family","tok","pub",[["7","Pixel",null,null,"n",[],[],null]],1,"x","y"]]""")
        reply("""{"done":1}""")
        assertEquals(PhoneTrackClient.ColorSaved.SAVED, client.setDeviceColor("tok", "Pixel", "#1e88e5"))
        assertEquals("/nc/index.php/apps/phonetrack/api/getsessions", server.takeRequest().target)
        val set = server.takeRequest()
        assertEquals("POST", set.method)
        assertEquals("/nc/index.php/apps/phonetrack/setDeviceColor", set.target)
        assertEquals("true", set.headers["OCS-APIRequest"])
        val body = JSONObject(set.body!!.utf8())
        assertEquals("tok", body.getString("session"))
        assertEquals(7, body.getInt("device"))
        assertEquals("#1e88e5", body.getString("color"))
    }

    @Test
    fun deviceColourInASessionThatIsNotTheUsers() {
        reply("""[["Family","tok","pub",[["7","Pixel",null,null,"n",[],[],null]],1,"x","y"]]""")
        reply("""{"done":2}""")
        assertEquals(PhoneTrackClient.ColorSaved.NOT_OWNER, client.setDeviceColor("tok", "Pixel", "#1e88e5"))
        reply("""[]""")
        assertEquals("an unknown device isn't sent", PhoneTrackClient.ColorSaved.NO_DEVICE, client.setDeviceColor("tok", "Pixel", "#1e88e5"))
    }

    @Test
    fun positionsWithLimitAndStart() {
        reply("""{"tok":[]}""")
        val session = DBSession(1, "tok", "Family", "https://x/", "pub", false, true)
        assertEquals(0, client.getSessionPositions(session, 100, 1765000000).locations.size)
        assertEquals("/nc/index.php/apps/phonetrack/api/getuserpositions/tok?limit=100&tsmin=1765000000", server.takeRequest().target)
        reply("""{"tok":[]}""")
        client.getSessionPositions(session, null, null)
        assertEquals("/nc/index.php/apps/phonetrack/api/getuserpositions/tok", server.takeRequest().target)
        reply("""{"tok":[]}""")
        client.getSessionPositions(session, 1000, 1765000000, offset = 2000)
        assertEquals("/nc/index.php/apps/phonetrack/api/getuserpositions/tok?limit=1000&tsmin=1765000000&offset=2000", server.takeRequest().target)
    }

    @Test
    fun shareAndCreateEncodeNames() {
        reply("""{"done":1,"code":0,"sharetoken":"abc"}""")
        assertEquals("abc", client.shareDevice("tok", "my phone"))
        assertEquals("/nc/index.php/apps/phonetrack/api/sharedevice/tok/my%20phone", server.takeRequest().target)
        reply("""{"done":0}""")
        assertNull(client.createSession("My trip"))
        assertEquals("/nc/index.php/apps/phonetrack/api/createsession/My%20trip", server.takeRequest().target)
    }

    @Test
    fun mapsPointIsJson() {
        reply("""{"deviceId":26}""")
        val params = mapOf(WebTrackHelper.PARAM_LAT to "49.25", WebTrackHelper.PARAM_LON to "-123.1", WebTrackHelper.PARAM_TIME to "1765000000")
        assertEquals(26, client.mapsAddPoint(params))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        val body = JSONObject(request.body!!.utf8())
        assertEquals("49.25", body.getString("lat"))
        assertEquals("-123.1", body.getString("lng"))
        assertEquals(false, body.has("altitude")) // absent values are left out
    }
}
