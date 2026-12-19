package net.eneiluj.nextcloud.phonetrack.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.SmsAlarmActivity

/**
 * The alarm an SMS can set off: it rings at full alarm volume, then puts the volume back. The
 * volume is also stored, so that if the app is killed while it rings, [restoreVolume] can put
 * it back when the app next starts. While it rings, a notification and, on a locked phone, a screen
 * let whoever has the phone stop it, unless that's turned off in the settings.
 */
@MainThread
object SmsAlarm {
    private const val TAG = "SmsAlarm"
    private const val VOLUME_BEFORE = "volume_before"
    private const val CHANNEL_ID = "sms_alarm"
    private const val NOTIFICATION_ID = 11112

    /** The longest it rings, in seconds. */
    const val MAX_SECONDS = 600

    /** Must match the file name excluded in the backup rules. */
    internal const val PREFS_NAME = "sms_alarm"

    // the alarm ringing, if any
    private var handler: Handler? = null
    private var ringtone: Ringtone? = null

    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()
    val isRinging: Boolean get() = ringing.value

    /** Rings for [seconds], within 1 to [MAX_SECONDS]; returns for how long. */
    fun start(context: Context, seconds: Int): Int {
        val app = context.applicationContext
        val duration = seconds.coerceIn(1, MAX_SECONDS)
        Log.d(TAG, "starting the alarm")
        val audio = audio(app)
        // saved for certain before the volume changes
        prefs(app).edit(commit = true) { putInt(VOLUME_BEFORE, audio.getStreamVolume(AudioManager.STREAM_ALARM)) }
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(app, sound)?.apply {
            @Suppress("DEPRECATION") // AudioAttributes would need a different stream setup; this keeps the alarm volume
            streamType = AudioManager.STREAM_ALARM
            play()
        }
        handler = Handler(Looper.getMainLooper()).apply { postDelayed({ stop(app) }, duration * 1000L) }
        _ringing.value = true
        if (hasStopButton(app)) showStopButton(app, duration)
        return duration
    }

    fun stop(context: Context) {
        Log.d(TAG, "stopping the alarm")
        handler?.removeCallbacksAndMessages(null)
        handler = null
        ringtone?.stop()
        ringtone = null
        _ringing.value = false
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        restoreVolume(context)
    }

    /** Settings → Stop button for the alarm. */
    private fun hasStopButton(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
        .getBoolean(context.getString(R.string.pref_key_sms_alarm_stop), true)

    /**
     * A notification, and [SmsAlarmActivity] by itself if the phone is locked. On a locked phone,
     * tapping a notification asks for an unlock unless it opens a screen allowed over the lock screen,
     * so the tap goes through that screen too.
     */
    private fun showStopButton(context: Context, seconds: Int) {
        val channel = NotificationChannel(
            CHANNEL_ID, context.getString(R.string.sms_alarm_channel), NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            // the alarm is loud enough
            setSound(null, null)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val stop = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, SmsAlarmStopReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun screen(requestCode: Int, stop: Boolean) = PendingIntent.getActivity(
            context, requestCode, SmsAlarmActivity.intent(context, stop),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify_24dp)
            .setContentTitle(context.getString(R.string.sms_alarm_notification))
            .setContentText(context.getString(R.string.sms_alarm_notification_hint))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(screen(1, stop = true))
            // without the permission for it, Android shows just the notification
            .setFullScreenIntent(screen(2, stop = false), true)
            // since Android 14, ongoing notifications can be swiped away
            .setDeleteIntent(stop)
            .addAction(0, context.getString(R.string.sms_alarm_stop), stop)
            // in case the app is killed while it rings
            .setTimeoutAfter(seconds * 1000L)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.d(TAG, "no permission to show notifications")
        }
    }

    /**
     * Puts back the alarm volume from before an alarm that's over or was cut off; does nothing if
     * there's none, or if the volume was changed since.
     */
    fun restoreVolume(context: Context) {
        if (isRinging) return
        val prefs = prefs(context)
        val before = prefs.getInt(VOLUME_BEFORE, -1)
        if (before == -1) return
        prefs.edit { remove(VOLUME_BEFORE) }
        val audio = audio(context)
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) != audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)) return
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, before, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "can't put the alarm volume back: $e")
        }
    }

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
