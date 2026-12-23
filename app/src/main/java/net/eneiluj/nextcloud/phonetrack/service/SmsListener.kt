package net.eneiluj.nextcloud.phonetrack.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Commands texted to the phone, starting with the keyword (Settings): a position by itself,
 * "alarm [seconds]", "startlogjobs [job]", "stoplogjobs [job]", "createlogjob [interval]" or
 * "help". Only senders allowed by [SmsSenders] are answered.
 */
class SmsListener : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // only the system may deliver SMS; the receiver is also protected by BROADCAST_SMS
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(context.getString(R.string.pref_key_sms), false)) return
        val keyword = prefs.getString(context.getString(R.string.pref_key_sms_keyword), "phonetrack")
        if (keyword.isNullOrEmpty()) return

        Log.d(TAG, "we received an SMS")
        try {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (messages.isNullOrEmpty()) return
            val from = messages.last().originatingAddress ?: return
            val content = messages.joinToString("") { it.messageBody.orEmpty() }
            if (LoggerService.DEBUG) {
                Log.d(TAG, "Received message: '$content'")
                Log.d(TAG, "current keyword: '$keyword'")
            }
            val args = commandWords(content, keyword) ?: return
            Log.d(TAG, "it starts with the keyword")
            if (!SmsSenders.isAllowed(context, from)) {
                // no reply either: an unknown sender learns nothing, not even that the keyword is right
                SystemLogger.w(TAG, "SMS command ignored: the sender isn't allowed (Settings → Who can send commands)")
                return
            }
            keywordReceived(args, from, context)
        } catch (e: Exception) {
            Log.d(TAG, "SMS Exception caught: ${e.message}")
        }
    }

    /** Job commands use the database: off the main thread, keeping the broadcast alive till done. */
    private fun inBackground(work: () -> Unit) {
        val pending = goAsync()
        BACKGROUND.execute {
            try {
                work()
            } catch (e: Exception) {
                Log.d(TAG, "SMS command failed: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }

    private fun keywordReceived(args: Array<String>, from: String, context: Context) {
        if (args.isEmpty()) {
            // send the position (not twice at once to the same number)
            SmsLocationWorker.request(context, from)
            return
        }
        // a job's name may be several words
        val jobName = if (args.size > 1) args.drop(1).joinToString(" ") else null
        when (args[0].lowercase(Locale.ROOT)) {
            "help" -> reply(context, from, helpText(context, keywordOf(context)))
            "alarm" -> startAlarm(context, from, args.getOrNull(1)?.toIntOrNull() ?: 60)
            "startlogjobs" -> inBackground { startOrStopLogjobs(context, true, from, jobName) }
            "stoplogjobs" -> inBackground { startOrStopLogjobs(context, false, from, jobName) }
            "createlogjob" -> {
                val interval = args.getOrNull(1)?.toIntOrNull() ?: 10
                inBackground { createLogjob(context, from, interval) }
            }
        }
    }

    /** Rings for [seconds]; a second "alarm" stops it. */
    private fun startAlarm(context: Context, from: String, seconds: Int) {
        if (SmsAlarm.isRinging) {
            SmsAlarm.stop(context)
            reply(context, from, context.getString(R.string.sms_alarm_stopped))
        } else {
            val ringing = SmsAlarm.start(context, seconds)
            reply(context, from, context.getString(R.string.sms_alarm_started, ringing))
        }
    }

    /** Turns the jobs called [jobName] (all of them if null) on or off. */
    internal fun startOrStopLogjobs(context: Context, start: Boolean, from: String, jobName: String?) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val resetOnToggle = prefs.getBoolean(context.getString(R.string.pref_key_reset_stats), false)
        val db = PhoneTrackSQLiteOpenHelper.getInstance(context)
        var toggled = 0
        var alreadyOn = 0
        var found = false
        for (job in db.logjobs) {
            val named = jobName == null || jobName == job.title
            if (named) found = true
            // the phone may be lost: started by text, a job logs in private places too
            if (named && start) SmsStartedJobs.add(context, job.id)
            if (named && job.isEnabled != start) {
                db.toggleEnabled(job, resetOnToggle)
                tellLoggerService(context, job.id)
                // update the job list, if it's showing
                context.sendBroadcast(
                    Intent(LoggerService.BROADCAST_LOCATION_UPDATED)
                        .putExtra(LoggerService.BROADCAST_EXTRA_PARAM, job.id)
                        .setPackage(context.packageName),
                )
                toggled++
            } else if (named && start) {
                // already on, but Battery Saver may have been holding it back until now
                tellLoggerService(context, job.id)
                alreadyOn++
            }
        }
        val reply = when {
            jobName != null && !found -> context.getString(R.string.sms_logjob_not_found, jobName)
            alreadyOn > 0 -> context.getString(R.string.sms_logjobs_started_already_on, toggled, alreadyOn)
            start -> context.getString(R.string.sms_logjobs_started, toggled)
            else -> context.getString(R.string.sms_logjobs_stopped, toggled)
        }
        reply(context, from, reply)
    }

    /** Creates a job logging to the first session, every [minTime] seconds. */
    internal fun createLogjob(context: Context, from: String, minTime: Int) {
        Log.d(TAG, "creating a log job")
        val db = PhoneTrackSQLiteOpenHelper.getInstance(context)
        val session = db.sessions.firstOrNull()
        if (session == null) {
            reply(context, from, context.getString(R.string.sms_logjob_creation_impossible))
            return
        }
        val job = DBLogjob(
            0, "sms", session.nextURL, session.token, "me", minTime, 0, 50,
            false, false, false, 0, false, true, 0, null, null, false,
            // made by text, most likely for a lost phone: it logs everywhere
            skipPlaces = false,
        )
        val id = db.addLogjob(job)
        SmsStartedJobs.add(context, id)
        tellLoggerService(context, id)
        // update the job list, if it's showing
        context.sendBroadcast(Intent(BROADCAST_LOGJOB_LIST_UPDATED).setPackage(context.packageName))
        reply(context, from, context.getString(R.string.sms_logjob_created, minTime, session.name))
    }

    private fun tellLoggerService(context: Context, jobId: Long) {
        context.startService(
            Intent(context, LoggerService::class.java)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, jobId),
        )
    }

    private fun reply(context: Context, to: String, content: String) {
        Sms.send(context, to, content)
    }

    companion object {
        private const val TAG = "SmsListener"
        const val BROADCAST_LOGJOB_LIST_UPDATED = "net.eneiluj.nextcloud.phonetrack.broadcast.logjob_list_updated"

        private val BACKGROUND = Executors.newSingleThreadExecutor()

        /** The keyword commands start with (Settings → SMS keyword). */
        fun keywordOf(context: Context): String =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getString(context.getString(R.string.pref_key_sms_keyword), null)?.trim()?.takeIf { it.isNotEmpty() } ?: "phonetrack"

        /** The list of commands, with the keyword they start with. */
        fun helpText(context: Context, keyword: String): String = context.getString(R.string.sms_help, keyword)

        /**
         * The words after the keyword if the text starts with it (none for a plain location request),
         * otherwise null. The keyword may be several words; case and spacing don't matter.
         */
        fun commandWords(message: String, keyword: String): Array<String>? {
            val text = message.trim().replace(Regex("\\s+"), " ")
            val kw = keyword.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
            if (kw.isEmpty()) return null
            val lower = text.lowercase(Locale.ROOT)
            return when {
                lower == kw -> emptyArray()
                // the command words keep their case (a job name, for one)
                lower.startsWith("$kw ") -> text.substring(kw.length + 1).split(" ").toTypedArray()
                else -> null
            }
        }
    }
}
