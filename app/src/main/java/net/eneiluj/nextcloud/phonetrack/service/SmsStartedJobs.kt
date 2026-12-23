package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The jobs started (or found running) by an SMS "startlogjobs", or made by "createlogjob": while
 * the phone may be lost they log everywhere, private places too, and whatever the Battery Saver
 * setting says, until they're turned off. Kept out of backups (a restored
 * job should leave its places out again).
 */
object SmsStartedJobs {
    private const val FILE = "sms_started_jobs"
    private const val KEY = "ids"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun ids(context: Context): Set<String> = prefs(context).getStringSet(KEY, null).orEmpty()

    fun has(context: Context, jobId: Long): Boolean = jobId.toString() in ids(context)

    fun add(context: Context, jobId: Long) = prefs(context).edit { putStringSet(KEY, ids(context) + jobId.toString()) }

    /** The job was turned off or deleted: it leaves private places out again (if set to). */
    fun remove(context: Context, jobId: Long) {
        if (has(context, jobId)) prefs(context).edit { putStringSet(KEY, ids(context) - jobId.toString()) }
    }
}
