package net.eneiluj.nextcloud.phonetrack.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Review D1–D3: PhoneTrack logging URLs shared into the app. */
public class DBLogjobTest {

    private static DBLogjob empty() {
        return new DBLogjob(0, "", "", "", "", 10, 0, 50,
                false, false, false,
                0, false, true, 0, null, null, false);
    }

    @Test
    public void parsesLogGetUrl() {
        DBLogjob lj = empty();
        assertTrue(lj.setAttrFromLoggingUrl(
                "https://cloud.example.com/index.php/apps/phonetrack/logGet/abc123/pixel?lat=1&lon=2"));
        assertEquals("https://cloud.example.com/", lj.getUrl());
        assertEquals("abc123", lj.getToken());
        assertEquals("pixel", lj.getDeviceName());
    }

    @Test
    public void parsesOsmandStyleUrl() {
        DBLogjob lj = empty();
        assertTrue(lj.setAttrFromLoggingUrl(
                "https://cloud.example.com/apps/phonetrack/log/osmand/abc123/pixel?lat={0}"));
        assertEquals("abc123", lj.getToken());
        assertEquals("pixel", lj.getDeviceName());
    }

    @Test
    public void rejectsOtherUrls() {
        assertFalse(empty().setAttrFromLoggingUrl("https://example.com/something"));
        assertFalse(empty().setAttrFromLoggingUrl(""));
    }
}
