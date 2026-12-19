package net.eneiluj.nextcloud.phonetrack.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Stops the alarm: its notification was swiped away, or the button in it pressed. */
class SmsAlarmStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = SmsAlarm.stop(context)
}
