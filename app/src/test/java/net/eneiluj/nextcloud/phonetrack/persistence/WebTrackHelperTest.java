package net.eneiluj.nextcloud.phonetrack.persistence;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** Review N3: values put into custom-job URLs. */
public class WebTrackHelperTest {

    private static Map<String, String> position() {
        Map<String, String> p = new HashMap<>();
        p.put(WebTrackHelper.PARAM_LAT, "49.25");
        p.put(WebTrackHelper.PARAM_LON, "-123.1");
        p.put(WebTrackHelper.PARAM_TIME, "1765000000");
        p.put(WebTrackHelper.PARAM_ALT, "70");
        p.put(WebTrackHelper.PARAM_ACCURACY, "5");
        p.put(WebTrackHelper.PARAM_SPEED, "0");
        p.put(WebTrackHelper.PARAM_BEARING, "180");
        p.put(WebTrackHelper.PARAM_SATELLITES, "9");
        p.put(WebTrackHelper.PARAM_BATTERY, "88");
        p.put(WebTrackHelper.PARAM_USERAGENT, "PhoneTrack/0.1.1 Pixel 6a");
        return p;
    }

    @Test
    public void fillsAllPlaceholders() {
        String url = "https://h/x?lat=%LAT&lon=%LON&t=%TIMESTAMP&alt=%ALT&acc=%ACC&spd=%SPD&dir=%DIR&sat=%SAT&bat=%BATT";
        assertEquals("https://h/x?lat=49.25&lon=-123.1&t=1765000000&alt=70&acc=5&spd=0&dir=180&sat=9&bat=88",
                WebTrackHelper.fillPlaceholders(url, position(), true));
    }

    @Test
    public void encodesValuesForGet() {
        assertEquals("https://h/x?ua=PhoneTrack%2F0.1.1%20Pixel%206a",
                WebTrackHelper.fillPlaceholders("https://h/x?ua=%UA", position(), true));
    }

    @Test
    public void leavesValuesRawForPost() {
        // the POST path splits the query and encodes each field itself
        assertEquals("https://h/x?ua=PhoneTrack/0.1.1 Pixel 6a",
                WebTrackHelper.fillPlaceholders("https://h/x?ua=%UA", position(), false));
    }

    @Test
    public void missingValueBecomesEmpty() {
        Map<String, String> p = position();
        p.remove(WebTrackHelper.PARAM_SATELLITES);
        assertEquals("https://h/x?sat=", WebTrackHelper.fillPlaceholders("https://h/x?sat=%SAT", p, true));
    }

    @Test
    public void encodeUrlComponentUsesPercent20AndEscapesReservedCharacters() {
        assertEquals("my%20phone%3F%23%25", WebTrackHelper.encodeUrlComponent("my phone?#%"));
    }
}
