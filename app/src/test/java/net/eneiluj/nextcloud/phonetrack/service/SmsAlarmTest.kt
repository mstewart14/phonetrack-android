package net.eneiluj.nextcloud.phonetrack.service

import android.app.Application
import android.media.AudioManager
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsAlarmTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = app.getSystemService(AudioManager::class.java)
    private val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    private var volume: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_ALARM, value, 0)

    @After
    fun stop() = SmsAlarm.stop(app)

    @Test
    fun volumeGoesBackWhenItEnds() {
        volume = 2
        assertEquals(30, SmsAlarm.start(app, 30))
        assertEquals(max, volume)
        ShadowLooper.idleMainLooper(29, TimeUnit.SECONDS)
        assertTrue(SmsAlarm.isRinging)
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        assertFalse(SmsAlarm.isRinging)
        assertEquals(2, volume)
    }

    @Test
    fun lengthIsLimited() {
        assertEquals(600, SmsAlarm.start(app, 99_999_999))
        SmsAlarm.stop(app)
        assertEquals(1, SmsAlarm.start(app, -5))
    }

    @Test
    fun volumeGoesBackAfterTheAppWasKilled() {
        // as an alarm leaves it: stored, and the volume up
        fun killed() {
            app.getSharedPreferences(SmsAlarm.PREFS_NAME, 0).edit(commit = true) { putInt("volume_before", 2) }
            volume = max
        }
        killed()
        SmsAlarm.restoreVolume(app)
        assertEquals(2, volume)

        volume = max
        SmsAlarm.restoreVolume(app)
        assertEquals("only once", max, volume)

        killed()
        volume = 3
        SmsAlarm.restoreVolume(app)
        assertEquals("changed since", 3, volume)
    }
}
