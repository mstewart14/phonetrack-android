package net.eneiluj.nextcloud.phonetrack.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/**
 * Real TLS connections to a local test server. "System" trust is a test root CA, standing in
 * for the platform's CAs; a self-signed server certificate stands in for a self-hosted server.
 */
class PinningTrustManagerTest {

    private val day = TimeUnit.DAYS.toMillis(1)

    private val rootCa = HeldCertificate.Builder().certificateAuthority(0).commonName("Test root CA").build()
    private val publicCert = HeldCertificate.Builder().signedBy(rootCa).addSubjectAlternativeName("localhost").build()
    private val selfSigned = HeldCertificate.Builder().commonName("self-signed").addSubjectAlternativeName("localhost").build()
    private val otherSelfSigned = HeldCertificate.Builder().commonName("other").addSubjectAlternativeName("localhost").build()
    // a typical home server certificate: names neither the host nor the IP it's reached by
    private val unnamedSelfSigned = HeldCertificate.Builder().commonName("nas").build()
    private val expiredSelfSigned = HeldCertificate.Builder().addSubjectAlternativeName("localhost")
        .validityInterval(System.currentTimeMillis() - 10 * day, System.currentTimeMillis() - day).build()

    private val system = HandshakeCertificates.Builder().addTrustedCertificate(rootCa.certificate).build().trustManager
    private lateinit var pins: TrustedCertificates
    private lateinit var trust: PinningTrustManager
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        pins = TrustedCertificates(FakeSharedPreferences())
        trust = PinningTrustManager(system, pins)
        server = MockWebServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun serve(cert: HeldCertificate) {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        server.enqueue(MockResponse.Builder().body("ok").build())
        server.start()
    }

    private fun get(): String {
        val connection = URL(server.url("/").toString()).openConnection() as HttpsURLConnection
        trust.configure(connection)
        return connection.inputStream.bufferedReader().use { it.readText() }
    }

    private fun expectUntrusted(reason: UntrustedCertificateException.Reason): UntrustedCertificateException {
        try {
            get()
            fail("connection should have been refused")
        } catch (e: IOException) {
            val untrusted = UntrustedCertificateException.find(e)
            assertNotNull("no UntrustedCertificateException in $e", untrusted)
            assertEquals(reason, untrusted!!.reason)
            return untrusted
        }
        throw AssertionError()
    }

    @Test
    fun systemTrustedCertificateIsAccepted() {
        serve(publicCert)
        assertEquals("ok", get())
    }

    @Test
    fun unknownSelfSignedCertificateIsRefusedWithTheCertificate() {
        serve(selfSigned)
        val e = expectUntrusted(UntrustedCertificateException.Reason.UNKNOWN)
        assertEquals("localhost", e.host)
        assertEquals(selfSigned.certificate, e.certificate)
        assertNull(e.pinned)
    }

    @Test
    fun pinnedSelfSignedCertificateIsAccepted() {
        pins.trust("localhost", selfSigned.certificate)
        serve(selfSigned)
        assertEquals("ok", get())
    }

    @Test
    fun pinnedCertificateWithoutTheHostNameIsAcceptedForItsHost() {
        pins.trust("localhost", unnamedSelfSigned.certificate)
        serve(unnamedSelfSigned)
        assertEquals("ok", get())
    }

    @Test
    fun certificatePinnedForAnotherHostIsRefused() {
        pins.trust("nextcloud.example", selfSigned.certificate)
        serve(selfSigned)
        expectUntrusted(UntrustedCertificateException.Reason.UNKNOWN)
    }

    @Test
    fun changedCertificateIsRefusedAndReportsTheOldOne() {
        pins.trust("localhost", selfSigned.certificate)
        serve(otherSelfSigned)
        val e = expectUntrusted(UntrustedCertificateException.Reason.CHANGED)
        assertEquals(otherSelfSigned.certificate, e.certificate)
        assertEquals(selfSigned.certificate, e.pinned)
    }

    @Test
    fun expiredCertificateIsRefusedEvenWhenPinned() {
        pins.trust("localhost", expiredSelfSigned.certificate)
        serve(expiredSelfSigned)
        expectUntrusted(UntrustedCertificateException.Reason.NOT_VALID_NOW)
    }

    @Test
    fun pinnedCertificateIsRefusedOnceItExpires() {
        pins.trust("localhost", selfSigned.certificate)
        trust = PinningTrustManager(system, pins) { Date(selfSigned.certificate.notAfter.time + day) }
        serve(selfSigned)
        expectUntrusted(UntrustedCertificateException.Reason.NOT_VALID_NOW)
    }

    @Test
    fun systemTrustedCertificateForTheWrongHostIsRefused() {
        val wrongHost = HeldCertificate.Builder().signedBy(rootCa).addSubjectAlternativeName("elsewhere.example").build()
        serve(wrongHost)
        try {
            get()
            fail("connection should have been refused")
        } catch (e: IOException) {
            // host name check failure, not a trust question
            assertNull(UntrustedCertificateException.find(e))
        }
    }

    @Test
    fun approvingANewCertificateReplacesTheOldOne() {
        pins.trust("LocalHost.", selfSigned.certificate)
        pins.trust("localhost", otherSelfSigned.certificate)
        assertEquals(1, pins.all().size)
        assertEquals(otherSelfSigned.certificate, pins.get("localhost")!!.certificate)
    }

    @Test
    fun fingerprintIsColonSeparatedHex() {
        val fp = TrustedCertificates.sha256(selfSigned.certificate)
        assertEquals(32 * 3 - 1, fp.length)
        assert(fp.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
    }

    @Test
    fun legacyStoreKeepsHostBoundEntriesAndTheNewestPerHost() {
        val older = HeldCertificate.Builder().commonName("old")
            .validityInterval(System.currentTimeMillis() - 20 * day, System.currentTimeMillis() + 300 * day).build()
        val newer = HeldCertificate.Builder().commonName("new")
            .validityInterval(System.currentTimeMillis() - 2 * day, System.currentTimeMillis() + 300 * day).build()
        val keyStore = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        keyStore.setCertificateEntry("cloud.example|AA:BB", older.certificate)
        keyStore.setCertificateEntry("cloud.example|CC:DD", newer.certificate)
        keyStore.setCertificateEntry("nas.lan|EE:FF", selfSigned.certificate)
        keyStore.setCertificateEntry("0123456789abcdef", otherSelfSigned.certificate) // old cert4android entry, no host

        assertEquals(2, LegacyTrustStore.importFrom(keyStore, pins))
        assertEquals(newer.certificate, pins.get("cloud.example")!!.certificate)
        assertEquals(selfSigned.certificate, pins.get("nas.lan")!!.certificate)
        assertEquals(2, pins.all().size)
    }

    @Test
    fun findDigsThroughWrappedErrors() {
        val inner = UntrustedCertificateException("h", selfSigned.certificate, UntrustedCertificateException.Reason.UNKNOWN)
        val wrapped = IOException("outer", javax.net.ssl.SSLHandshakeException("mid").apply { initCause(inner) })
        assertSame(inner, UntrustedCertificateException.find(wrapped))
        assertNull(UntrustedCertificateException.find(IOException("plain")))
    }
}
