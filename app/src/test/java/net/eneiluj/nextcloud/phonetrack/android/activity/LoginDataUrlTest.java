package net.eneiluj.nextcloud.phonetrack.android.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Review B3: the nc://login/ link the login page hands back. */
public class LoginDataUrlTest {

    private static final String PREFIX = "nc://login/";

    @Test
    public void parsesAllFields() {
        SettingsActivity.LoginUrlInfo info = SettingsActivity.parseLoginDataUrl(PREFIX,
                "nc://login/server:https://cloud.example.com&user:alice%40example.com&password:a%26b%3Ac");
        assertEquals("https://cloud.example.com", info.serverAddress);
        assertEquals("alice@example.com", info.username);
        assertEquals("a&b:c", info.password);
    }

    @Test
    public void missingFieldIsNull() {
        SettingsActivity.LoginUrlInfo info = SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/user:alice");
        assertNull(info.serverAddress);
        assertNull(info.password);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnknownField() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/server:https://h&evil:x");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsTooManyFields() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://login/server:a&user:b&password:c&user:d");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsTooShort() {
        SettingsActivity.parseLoginDataUrl(PREFIX, "nc://log");
    }
}
