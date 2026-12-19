package net.eneiluj.nextcloud.phonetrack.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.AudioManager
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.SmsAlarmActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsAlarmTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = app.getSystemService(AudioManager::class.java)
    private val settings = PreferenceManager.getDefaultSharedPreferences(app)
    private val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    private var volume: Int
        get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_ALARM, value, 0)

    @After
    fun stop() {
        SmsAlarm.stop(app)
        settings.edit(commit = true) { clear() }
    }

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

    private fun shown(): List<Notification> =
        shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun theStopButtonStopsIt() {
        volume = 2
        SmsAlarm.start(app, 30)
        val notification = shown().single()
        assertEquals(Notification.VISIBILITY_PUBLIC, notification.visibility)
        val stop = notification.actions.single()
        assertEquals("Stop", stop.title.toString())
        stop.actionIntent.send()
        ShadowLooper.idleMainLooper()
        assertFalse(SmsAlarm.isRinging)
        assertEquals(2, volume)
        assertTrue(shown().isEmpty())
    }

    @Test
    fun swipingTheNotificationAwayStopsIt() {
        SmsAlarm.start(app, 30)
        shown().single().deleteIntent.send()
        ShadowLooper.idleMainLooper()
        assertFalse(SmsAlarm.isRinging)
    }

    private fun open(intent: PendingIntent) =
        Robolectric.buildActivity(SmsAlarmActivity::class.java, shadowOf(intent).savedIntent)

    @Test
    fun tappingTheNotificationStopsIt() {
        SmsAlarm.start(app, 30)
        val tap = shown().single().contentIntent
        // a broadcast would need the phone unlocked
        assertTrue(shadowOf(tap).isActivity)
        val screen = open(tap).create().get()
        assertFalse(SmsAlarm.isRinging)
        assertTrue(screen.isFinishing)
    }

    @Test
    fun tappingTheNotificationStopsItWithTheScreenOpen() {
        SmsAlarm.start(app, 30)
        val notification = shown().single()
        val screen = open(notification.fullScreenIntent).setup()
        screen.newIntent(shadowOf(notification.contentIntent).savedIntent)
        ShadowLooper.idleMainLooper()
        assertFalse(SmsAlarm.isRinging)
        assertTrue(screen.get().isFinishing)
    }

    @Test
    fun theScreenStaysWhileItRingsAndClosesWhenItEnds() {
        SmsAlarm.start(app, 30)
        val screen = open(shown().single().fullScreenIntent).setup().get()
        ShadowLooper.idleMainLooper(20, TimeUnit.SECONDS)
        assertTrue(SmsAlarm.isRinging)
        assertFalse(screen.isFinishing)
        ShadowLooper.idleMainLooper(11, TimeUnit.SECONDS)
        assertTrue(screen.isFinishing)
    }

    @Test
    fun theScreenClosesIfNothingRings() {
        assertTrue(Robolectric.buildActivity(SmsAlarmActivity::class.java).create().get().isFinishing)
    }

    @Test
    fun theStopButtonCanBeTurnedOff() {
        settings.edit(commit = true) { putBoolean(app.getString(R.string.pref_key_sms_alarm_stop), false) }
        SmsAlarm.start(app, 30)
        assertTrue(SmsAlarm.isRinging)
        assertTrue(shown().isEmpty())
    }

    @Test
    fun theNotificationGoesWhenTheAlarmEnds() {
        SmsAlarm.start(app, 30)
        assertEquals(1, shown().size)
        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)
        assertTrue(shown().isEmpty())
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
