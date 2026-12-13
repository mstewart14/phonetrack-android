package net.eneiluj.nextcloud.phonetrack.android.jobedit

import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric for URLUtil, which checks the address
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JobFormTest {

    private val phonetrack = JobForm(
        JobKind.PHONETRACK, title = "Log", url = "https://cloud.example.org", token = "tok", deviceName = "phone",
        minTime = "60", minDistance = "5", minAccuracy = "50", timeout = "30",
    )

    @Test
    fun completePhoneTrackJobIsValid() {
        assertEquals(emptySet<JobField>(), phonetrack.invalidFields())
    }

    @Test
    fun emptyAndBadFieldsAreMarked() {
        val form = phonetrack.copy(title = "", url = "not a url", token = "", deviceName = "", minAccuracy = "0", minDistance = "")
        assertEquals(
            setOf(JobField.TITLE, JobField.URL, JobField.TOKEN, JobField.DEVICE_NAME, JobField.MIN_ACCURACY, JobField.MIN_DISTANCE),
            form.invalidFields(),
        )
    }

    @Test
    fun mapsJobsNeedNoAddressAndCustomJobsNoToken() {
        val maps = JobForm(JobKind.MAPS, title = "Maps", timeout = "0")
        assertTrue(maps.isValid)
        val custom = JobForm(JobKind.CUSTOM, title = "Custom", url = "https://example.org/log?lat=%LAT", timeout = "0")
        assertTrue(custom.isValid)
    }

    @Test
    fun minimumTimeAndTimeoutFollowTheMode() {
        assertTrue(JobField.MIN_TIME in phonetrack.copy(minTime = "0").invalidFields())
        // significant motion with the interval: at least 30 s
        val sig = phonetrack.copy(sigMotion = true, sigMotionInterval = true, minTime = "29", timeout = "0")
        assertTrue(JobField.MIN_TIME in sig.invalidFields())
        assertTrue(sig.copy(minTime = "30").isValid)
        // the timeout must be shorter than the minimum time
        assertTrue(JobField.TIMEOUT in phonetrack.copy(timeout = "60").invalidFields())
    }

    @Test
    fun rowsShownFollowSignificantMotion() {
        assertTrue(phonetrack.showKeepGpsOn)
        assertFalse(phonetrack.showSigMotionInterval)
        val sig = phonetrack.copy(sigMotion = true, sigMotionInterval = false)
        assertFalse(sig.showKeepGpsOn)
        assertFalse(sig.showMinTime)
        assertTrue(sig.showSigMotionInterval)
        assertFalse(sig.showSigMotionMixed)
        val mixed = sig.copy(sigMotionInterval = true, sigMotionMixed = true)
        assertTrue(mixed.minTimeIsMixed)
        assertFalse(mixed.showSigMotionInterval)
    }

    @Test
    fun savedValuesMatchTheOldEditors() {
        val sigOnly = phonetrack.copy(sigMotion = true, sigMotionInterval = false, keepGpsOn = true).saved()
        assertEquals(0, sigOnly.minTime) // no interval
        assertFalse(sigOnly.keepGpsOn) // not with significant motion
        val custom = JobForm(JobKind.CUSTOM, title = "C", url = "https://x.org", post = true, json = true, login = "", password = "pw").saved()
        assertNull(custom.login)
        assertEquals("pw", custom.password)
        assertTrue(custom.json)
        val maps = JobForm(JobKind.MAPS, title = "M", url = "leftover", token = "t").saved()
        assertEquals("", maps.url)
        assertEquals("", maps.token)
    }

    @Test
    fun presetsSetTheirValues() {
        val battery = phonetrack.withPreset(Preset.BATTERY, sigMotionSupported = true)
        assertEquals(listOf("300", "20", "100", "60"), listOf(battery.minTime, battery.minDistance, battery.minAccuracy, battery.timeout))
        assertTrue(battery.sigMotion)
        assertTrue(battery.isValid)
        assertFalse(phonetrack.withPreset(Preset.DRIVE, sigMotionSupported = false).sigMotion)
        assertTrue(phonetrack.withPreset(Preset.PRECISION, sigMotionSupported = true).keepGpsOn)
    }

    @Test
    fun lightPresetsSleepUntilMovedAndTimeOut() {
        for (preset in listOf(Preset.BIKE_LIGHT, Preset.WALK_LIGHT, Preset.DRIVE_LIGHT)) {
            val withSensor = phonetrack.withPreset(preset, sigMotionSupported = true)
            assertTrue(withSensor.sigMotion)
            assertTrue(withSensor.sigMotionInterval)
            assertFalse(withSensor.sigMotionMixed)
            assertFalse(withSensor.keepGpsOn)
            assertTrue(withSensor.timeout.toInt() > 0)
            assertTrue(withSensor.isValid)
            // without the sensor, the time-out still caps each fix
            val without = phonetrack.withPreset(preset, sigMotionSupported = false)
            assertFalse(without.sigMotion)
            assertEquals(withSensor.timeout, without.timeout)
            assertTrue(without.isValid)
        }
        val walk = phonetrack.withPreset(Preset.WALK_LIGHT, sigMotionSupported = true)
        assertEquals(listOf("30", "5", "30", "20"), listOf(walk.minTime, walk.minDistance, walk.minAccuracy, walk.timeout))
        // the original presets are unchanged
        val oldWalk = phonetrack.withPreset(Preset.WALK, sigMotionSupported = true)
        assertEquals(listOf("10", "3", "20", "0"), listOf(oldWalk.minTime, oldWalk.minDistance, oldWalk.minAccuracy, oldWalk.timeout))
        assertFalse(oldWalk.sigMotion)
    }

    @Test
    fun formRoundTripsAJobUnchanged() {
        val job = DBLogjob(
            7, "Log", "https://cloud.example.org", "tok", "phone", 0, 20, 100, false,
            true, false, 60, false, true, 3, null, null, false,
        )
        val form = JobForm.from(JobKind.PHONETRACK, job, sigMotionSupported = true)
        assertFalse(form.sigMotionInterval) // a zero minimum time means no interval
        assertFalse(form.differsFrom(job))
        assertTrue(form.copy(title = "Other").differsFrom(job))
        // private places: left out unless the job keeps them
        assertTrue(form.skipPlaces)
        assertTrue(form.copy(skipPlaces = false).differsFrom(job))
        assertFalse(form.copy(skipPlaces = false).saved().toLogjob().skipPlaces)
        val keeps = JobForm.from(JobKind.PHONETRACK, job.apply { skipPlaces = false }, sigMotionSupported = true)
        assertFalse(keeps.skipPlaces)
    }

    @Test
    fun loggingUrlsAreRead() {
        assertEquals(
            PhoneTrackLoggingUrl("https://cloud.example.org/", "abc123", "phone"),
            PhoneTrackLoggingUrl.parse("https://cloud.example.org/index.php/apps/phonetrack/logGet/abc123/phone?lat=1&lon=2"),
        )
        assertEquals(
            PhoneTrackLoggingUrl("https://cloud.example.org", "abc123", "phone"),
            PhoneTrackLoggingUrl.parse("https://cloud.example.org/apps/phonetrack/log/osmand/abc123/phone?lat=1"),
        )
        assertNull(PhoneTrackLoggingUrl.parse("https://example.org/somewhere"))
    }
}
