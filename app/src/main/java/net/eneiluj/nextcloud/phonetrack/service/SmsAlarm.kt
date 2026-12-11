package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.core.content.edit

/**
 * The alarm an SMS can set off: it rings at full alarm volume, then puts the volume back. The
 * volume is also stored, so that if the app is killed while it rings, [restoreVolume] can put
 * it back when the app next starts.
 */
@MainThread
object SmsAlarm {
    private const val TAG = "SmsAlarm"
    private const val VOLUME_BEFORE = "volume_before"

    /** The longest it rings, in seconds. */
    const val MAX_SECONDS = 600

    /** Must match the file name excluded in the backup rules. */
    internal const val PREFS_NAME = "sms_alarm"

    // the alarm ringing, if any
    private var handler: Handler? = null
    private var ringtone: Ringtone? = null

    val isRinging: Boolean get() = handler != null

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
        return duration
    }

    fun stop(context: Context) {
        Log.d(TAG, "stopping the alarm")
        handler?.removeCallbacksAndMessages(null)
        handler = null
        ringtone?.stop()
        ringtone = null
        restoreVolume(context)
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
