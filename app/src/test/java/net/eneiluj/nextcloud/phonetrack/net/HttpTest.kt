package net.eneiluj.nextcloud.phonetrack.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The shared client's rules, against a local test server. */
class HttpTest {

    private val selfSigned = HeldCertificate.Builder().commonName("self-signed").addSubjectAlternativeName("localhost").build()
    // "system" trust: a test root CA that signed none of the servers here
    private val rootCa = HeldCertificate.Builder().certificateAuthority(0).commonName("Test root CA").build()
    private val system = HandshakeCertificates.Builder().addTrustedCertificate(rootCa.certificate).build().trustManager
    private val pins = TrustedCertificates(FakeSharedPreferences())
    private val allowed = AllowedHttpAddresses(FakeSharedPreferences())
    private val client: OkHttpClient = Http.build(PinningTrustManager(system, pins), allowed, "test-agent")
    private val server = MockWebServer()

    @After
    fun tearDown() {
        server.close()
    }

    private fun https() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(selfSigned).build().sslSocketFactory())
    }

    private fun reply(code: Int = 200, body: String = "ok", location: String? = null) {
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { if (location != null) setHeader("Location", location) }.build())
    }

    private fun get(path: String = "/"): String =
        client.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.body.string() }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw AssertionError("expected ${T::class.simpleName}, got $e", e)
        }
        fail("expected ${T::class.simpleName}")
        throw AssertionError()
    }

    @Test
    fun pinnedSelfSignedCertificateWorks() {
        https()
        reply()
        server.start()
        pins.trust("localhost", selfSigned.certificate)
        assertEquals("ok", get())
    }

    @Test
    fun unpinnedSelfSignedCertificateIsRefused() {
        https()
        reply()
        server.start()
        val e = expect<IOException> { get() }
        assertEquals(UntrustedCertificateException.Reason.UNKNOWN, UntrustedCertificateException.find(e)!!.reason)
    }

    @Test
    fun plainHttpIsRefusedBeforeConnecting() {
        reply()
        server.start()
        expect<CleartextNotAllowedException> { get() }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun plainHttpWorksWhenAllowed() {
        reply()
        server.start()
        allowed.set(server.url("/").toString(), true)
        assertEquals("ok", get())
    }

    @Test
    fun noPlainHttpWithoutAllowedAddresses() {
        reply()
        server.start()
        val strict = Http.build(PinningTrustManager(system, pins), null, "test-agent")
        expect<CleartextNotAllowedException> {
            strict.newCall(Request.Builder().url(server.url("/")).build()).execute()
        }
    }

    @Test
    fun userAgentIsSent() {
        https()
        reply()
        server.start()
        pins.trust("localhost", selfSigned.certificate)
        get()
        assertEquals("test-agent", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun sameHostRedirectIsFollowedWithTheSameRequest() {
        https()
        reply(code = 307, location = "/moved")
        reply(body = "moved ok")
        server.start()
        pins.trust("localhost", selfSigned.certificate)
        val request = Request.Builder().url(server.url("/log"))
            .header("Authorization", "Basic abc")
            .post("lat=1".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        assertEquals("moved ok", client.newCall(request).execute().use { it.body.string() })
        server.takeRequest()
        val second = server.takeRequest()
        assertEquals("/moved", second.target)
        assertEquals("POST", second.method)
        assertEquals("lat=1", second.body!!.utf8())
        assertEquals("Basic abc", second.headers["Authorization"])
    }

    @Test
    fun redirectToAnotherHostIsRefused() {
        https()
        server.start()
        reply(code = 302, location = "https://127.0.0.1:${server.port}/elsewhere")
        pins.trust("localhost", selfSigned.certificate)
        val e = expect<ServerException> { get() }
        assertEquals(302, e.code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectFromHttpsToHttpIsRefused() {
        https()
        server.start()
        reply(code = 301, location = "http://localhost:${server.port}/clear")
        pins.trust("localhost", selfSigned.certificate)
        allowed.set("http://localhost:${server.port}/", true) // even when HTTP is allowed there
        expect<ServerException> { get() }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun redirectLoopsStop() {
        https()
        repeat(7) { reply(code = 302, location = "/again") }
        server.start()
        pins.trust("localhost", selfSigned.certificate)
        val e = expect<ServerException> { get() }
        assertTrue(e.message!!.startsWith("Illegal redirect"))
        assertEquals(6, server.requestCount) // the first request and 5 redirects
    }

    @Test
    fun statusErrorsReadLikeBefore() {
        assertEquals("Authorization failure: 401", ServerException.forStatus(401).message)
        assertEquals("HTTP error code: 500", ServerException.forStatus(500).message)
        assertNotNull(ServerException.badReply(IllegalStateException()).cause)
    }
}
