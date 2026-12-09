package net.eneiluj.nextcloud.phonetrack.android.account

import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.FakeSharedPreferences
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginGrantsTest {

    private val pins = TrustedCertificates(FakeSharedPreferences())
    private val http = AllowedHttpAddresses(FakeSharedPreferences())
    private val grants = LoginGrants(pins, http)

    private val oldCert = HeldCertificate.Builder().commonName("old").build().certificate
    private val newCert = HeldCertificate.Builder().commonName("new").build().certificate

    @Test
    fun abandonedLoginForgetsWhatItAllowed() {
        grants.allowHttp("http://nas.home:8080/")
        grants.aboutToTrust("Cloud.Home")
        pins.trust("cloud.home", newCert)
        grants.revoke()
        assertFalse(http.isAllowed("http://nas.home:8080/"))
        assertNull(pins.get("cloud.home"))
    }

    @Test
    fun completedLoginKeepsIt() {
        grants.allowHttp("http://nas.home:8080/")
        grants.aboutToTrust("cloud.home")
        pins.trust("cloud.home", newCert)
        grants.keep("http://nas.home:8080/")
        grants.revoke()
        assertTrue(http.isAllowed("http://nas.home:8080/"))
        assertEquals(newCert, pins.get("cloud.home")?.certificate)
    }

    @Test
    fun httpIsDroppedWhenTheServerHandsBackHttps() {
        grants.allowHttp("http://cloud.home/")
        grants.keep("https://cloud.home/")
        assertFalse(http.isAllowed("http://cloud.home/"))
        // and kept for the same address, however it's written
        grants.allowHttp("http://cloud.home/")
        grants.keep("HTTP://Cloud.Home:80/nextcloud/")
        assertTrue(http.isAllowed("http://cloud.home/"))
    }

    @Test
    fun whatWasAllowedBeforeStays() {
        http.set("http://nas.home:8080/", true)
        pins.trust("cloud.home", oldCert, acceptedAt = 1000)
        grants.allowHttp("http://nas.home:8080/")
        grants.aboutToTrust("cloud.home")
        pins.trust("cloud.home", newCert) // a changed certificate, trusted during the attempt
        grants.aboutToTrust("cloud.home") // asked again: the first "before" counts
        grants.revoke()
        assertTrue(http.isAllowed("http://nas.home:8080/"))
        val pin = pins.get("cloud.home")
        assertEquals(oldCert, pin?.certificate)
        assertEquals(1000L, pin?.acceptedAt)
    }

    @Test
    fun refusedCertificateLeavesNothingToUndo() {
        pins.trust("cloud.home", oldCert)
        grants.aboutToTrust("cloud.home")
        grants.revoke()
        assertEquals(oldCert, pins.get("cloud.home")?.certificate)
    }
}
