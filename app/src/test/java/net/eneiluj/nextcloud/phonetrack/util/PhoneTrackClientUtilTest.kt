package net.eneiluj.nextcloud.phonetrack.util

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.FakeSharedPreferences
import net.eneiluj.nextcloud.phonetrack.net.Http
import net.eneiluj.nextcloud.phonetrack.net.PinningTrustManager
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil.LoginStatus
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PhoneTrackClientUtilTest {

    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val pins = TrustedCertificates(FakeSharedPreferences())
    private val ca = HeldCertificate.Builder().certificateAuthority(0).build()
    private val http = Http.build(
        PinningTrustManager(HandshakeCertificates.Builder().addTrustedCertificate(ca.certificate).build().trustManager, pins),
        AllowedHttpAddresses(FakeSharedPreferences()), "x",
    )
    private val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun login(code: Int): LoginStatus {
        server.enqueue(MockResponse.Builder().code(code).build())
        return PhoneTrackClientUtil.isValidLogin(http, server.url("/nc/").toString(), "ann", "pw")
    }

    @Test
    fun loginOutcomes() {
        pins.trust("localhost", cert.certificate)
        assertEquals(LoginStatus.OK, login(200))
        assertEquals("/nc/index.php/apps/files/", server.takeRequest().target)
        assertEquals(LoginStatus.AUTH_FAILED, login(401))
        assertEquals(LoginStatus.AUTH_FAILED, login(403))
        assertEquals(LoginStatus.SERVER_FAILED, login(500))
    }

    @Test
    fun untrustedCertificateIsPassedUpToAsk() {
        try {
            login(200)
            fail("the login screen must get the certificate")
        } catch (e: UntrustedCertificateException) {
            assertEquals(UntrustedCertificateException.Reason.UNKNOWN, e.reason)
        }
    }

    @Test
    fun plainHttpAndBadAddressesFailToConnect() {
        assertEquals(LoginStatus.CONNECTION_FAILED, PhoneTrackClientUtil.isValidLogin(http, "http://localhost:${server.port}/", "a", "b"))
        assertEquals(LoginStatus.CONNECTION_FAILED, PhoneTrackClientUtil.isValidLogin(http, "htp://x/", "a", "b"))
    }

    @Test
    fun formatURL() {
        for ((input, expected) in listOf(
            "example.com/" to "https://example.com/",
            "http://example.com/" to "http://example.com/",
            "example.com/index.php" to "https://example.com/",
            "example.com/index.php/" to "https://example.com/",
            "example.com/index.php/apps" to "https://example.com/",
            "example.com/index.php/apps/phonetrack" to "https://example.com/",
            "example.com/index.php/apps/phonetrack/api" to "https://example.com/",
            "example.com/index.php/apps/phonetrack/api/v0.2" to "https://example.com/",
            "example.com/index.php/apps/phonetrack/api/v0.2/phonetrack" to "https://example.com/",
            "example.com/nextcloud" to "https://example.com/nextcloud/",
            "http://example.com:443/nextcloud/index.php/apps/phonetrack/api/v0.2/phonetrack" to "http://example.com:443/nextcloud/",
        )) assertEquals(input, expected, PhoneTrackClientUtil.formatURL(input))
    }

    @Test
    fun isHttp() {
        assertTrue(PhoneTrackClientUtil.isHttp("http://example.com"))
        assertTrue(PhoneTrackClientUtil.isHttp("http://www.example.com/"))
        assertFalse(PhoneTrackClientUtil.isHttp("https://www.example.com/"))
        assertFalse(PhoneTrackClientUtil.isHttp(null))
    }
}
