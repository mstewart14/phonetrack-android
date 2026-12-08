package net.eneiluj.nextcloud.phonetrack.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URL

class AllowedHttpAddressesTest {

    private val allowed = AllowedHttpAddresses(FakeSharedPreferences())

    @Test
    fun httpsIsAlwaysAllowed() {
        assertTrue(allowed.isAllowed("https://cloud.example/index.php"))
        allowed.check(URL("https://cloud.example/"))
    }

    @Test
    fun httpIsRefusedByDefault() {
        assertFalse(allowed.isAllowed("http://cloud.example/"))
        try {
            allowed.check(URL("http://cloud.example/log"))
            fail("plain HTTP should be refused")
        } catch (e: CleartextNotAllowedException) {
            assertEquals("cloud.example", e.host)
        }
    }

    @Test
    fun allowingAnAddressCoversThatHostAndPortOnly() {
        allowed.set("http://nas.lan:8080/track?x=1", true)
        assertTrue(allowed.isAllowed("http://NAS.lan:8080/other"))
        assertFalse(allowed.isAllowed("http://nas.lan/"))          // port 80
        assertFalse(allowed.isAllowed("http://nas.lan:8081/"))
        assertFalse(allowed.isAllowed("http://other.lan:8080/"))
    }

    @Test
    fun defaultPortMatchesExplicitPort() {
        allowed.set("http://nas.lan/", true)
        assertTrue(allowed.isAllowed("http://nas.lan:80/x"))
    }

    @Test
    fun withdrawingRemovesTheAddress() {
        allowed.set("http://nas.lan/", true)
        allowed.set("http://nas.lan/", false)
        assertFalse(allowed.isAllowed("http://nas.lan/"))
        assertTrue(allowed.addresses().isEmpty())
    }

    @Test
    fun malformedAddressesAreRefused() {
        assertFalse(allowed.isAllowed("not a url"))
        allowed.set("not a url", true)
        assertTrue(allowed.addresses().isEmpty())
    }

    @Test
    fun findsTheErrorInsideWrappers() {
        val inner = CleartextNotAllowedException("h")
        assertEquals(inner, CleartextNotAllowedException.find(RuntimeException(java.io.IOException(inner))))
    }

    @Test
    fun removeStopsAllowingOnlyThatAddress() {
        allowed.set("http://nas.lan:8080/log", true)
        allowed.set("http://printer.lan/", true)
        assertEquals(setOf("nas.lan:8080", "printer.lan:80"), allowed.addresses())
        allowed.remove("nas.lan:8080")
        assertFalse(allowed.isAllowed("http://nas.lan:8080/log"))
        assertTrue(allowed.isAllowed("http://printer.lan/"))
        assertEquals(setOf("printer.lan:80"), allowed.addresses())
    }
}
