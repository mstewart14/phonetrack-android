package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat

/** Sends texts. */
object Sms {
    private const val TAG = "Sms"

    /**
     * Texts [content] to [to], in several parts if it's too long for one (160 characters, or 70
     * when any isn't in the basic alphabet). False if the app may not send texts.
     */
    fun send(context: Context, to: String, content: String): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "no permission to send texts")
            return false
        }
        val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        }
        val parts = manager.divideMessage(content)
        if (parts.size > 1) {
            manager.sendMultipartTextMessage(to, null, parts, null, null)
        } else {
            manager.sendTextMessage(to, null, content, null, null)
        }
        if (LoggerService.DEBUG) Log.d(TAG, "Send SMS: $content")
        return true
    }
}
