package net.eneiluj.nextcloud.phonetrack.util

import android.annotation.SuppressLint
import android.content.Context

/**
 * The passwords of custom jobs, by job id, in their own preferences file. Like the account's
 * ([CredentialStore]) it's excluded from Android backups and device transfers, which the
 * database isn't: see res/xml/backup_rules.xml and res/xml/data_extraction_rules.xml.
 */
object JobPasswords {

    /** Must match the file name excluded in the backup rules. */
    internal const val PREFS_NAME = "job_credentials"

    fun get(context: Context, jobId: Long): String? = prefs(context).getString(jobId.toString(), null)

    /** Saves a job's password, or removes it if there's none. Returns whether it's on disk. */
    @SuppressLint("UseKtx") // KTX's edit doesn't say whether commit worked
    fun set(context: Context, jobId: Long, password: String?): Boolean {
        val prefs = prefs(context)
        val key = jobId.toString()
        if (password.isNullOrEmpty()) {
            return !prefs.contains(key) || prefs.edit().remove(key).commit()
        }
        return prefs.edit().putString(key, password).commit()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
