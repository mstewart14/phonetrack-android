package net.eneiluj.nextcloud.phonetrack.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review D1–D3: PhoneTrack logging URLs shared into the app. */
class DBLogjobTest {

    private fun empty() = DBLogjob(0, "", "", "", "", 10, 0, 50, false, false, false, 0, false, true, 0, null, null, false)

    @Test
    fun parsesLogGetUrl() {
        val lj = empty()
        assertTrue(lj.setAttrFromLoggingUrl("https://cloud.example.com/index.php/apps/phonetrack/logGet/abc123/pixel?lat=1&lon=2"))
        assertEquals("https://cloud.example.com/", lj.url)
        assertEquals("abc123", lj.token)
        assertEquals("pixel", lj.deviceName)
    }

    @Test
    fun parsesOsmandStyleUrl() {
        val lj = empty()
        assertTrue(lj.setAttrFromLoggingUrl("https://cloud.example.com/apps/phonetrack/log/osmand/abc123/pixel?lat={0}"))
        assertEquals("abc123", lj.token)
        assertEquals("pixel", lj.deviceName)
    }

    @Test
    fun aTrailingSlashDoesNotShiftTheParts() {
        val lj = empty()
        assertTrue(lj.setAttrFromLoggingUrl("https://cloud.example.com/apps/phonetrack/logGet/abc123/pixel/"))
        assertEquals("abc123", lj.token)
        assertEquals("pixel", lj.deviceName)
    }

    @Test
    fun rejectsOtherUrls() {
        assertFalse(empty().setAttrFromLoggingUrl("https://example.com/something"))
        assertFalse(empty().setAttrFromLoggingUrl(""))
        assertFalse(empty().setAttrFromLoggingUrl("https://example.com/apps/phonetrack/"))
    }

    @Test
    fun onlyAJobWithServerTokenAndDeviceLogsToPhoneTrack() {
        assertFalse(empty().isPhonetrack)
        assertTrue(DBLogjob(0, "", "https://c/", "t", "d", 10, 0, 50, false, false, false, 0, false, true, 0, null, null, false).isPhonetrack)
    }
}
