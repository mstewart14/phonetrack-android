package net.eneiluj.nextcloud.phonetrack.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R

/**
 * Starts logging when the phone has booted, and again after the app is updated (an update
 * stops the running service and nothing else restarts it). Both follow the "Auto start"
 * setting; the service itself decides which jobs log.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in STARTING_ACTIONS) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (prefs.getBoolean(context.getString(R.string.pref_key_autostart), false)) {
            context.startForegroundService(Intent(context, LoggerService::class.java))
        }
    }

    companion object {
        private val STARTING_ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
