package net.eneiluj.nextcloud.phonetrack.android.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Review B3: the nc://login/ link the login page hands back. */
class LoginDataUrlTest {

    @Test
    fun parsesAllFields() {
        val info = SettingsActivity.parseLoginDataUrl(
            PREFIX, "nc://login/server:https://cloud.example.com&user:alice%40example.com&password:a%26b%3Ac",
        )
        assertEquals("https://cloud.example.com", info.serverAddress)
        assertEquals("alice@example.com", info.username)
        assertEquals("a&b:c", info.password)
    }

    @Test
    fun missingFieldIsNull() {
        val info = SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/user:alice")
        assertNull(info.serverAddress)
        assertNull(info.password)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownField() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/server:https://h&evil:x")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooManyFields() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/server:a&user:b&password:c&user:d")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooShort() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://log")
    }

    private companion object {
        const val PREFIX = "nc://login/"
    }

    @Test
    fun sameHostIgnoresCaseSchemePortAndPath() {
        assertTrue(SettingsActivity.sameHost("https://Cloud.example/nc/", "http://cloud.example:8080"))
        assertFalse(SettingsActivity.sameHost("https://cloud.example.evil.test/", "https://cloud.example/"))
        assertFalse(SettingsActivity.sameHost("https://cloud.example@evil.test/", "https://cloud.example/"))
        assertFalse(SettingsActivity.sameHost("not an address", "not an address"))
    }
}
