package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.util.UUID

/**
 * The last position sent by SMS, kept until its notification is opened. It says where the phone
 * was and who asked, so it has its own preferences file, excluded from Android backups and
 * device transfers (see res/xml/backup_rules.xml and res/xml/data_extraction_rules.xml).
 */
object SentSms {

    /** Must match the file name excluded in the backup rules. */
    internal const val PREFS_NAME = "sent_sms"

    private const val ID = "smsinfoId"
    private const val CONTENT = "smsinfoContent"
    private const val FROM = "smsinfoFrom"

    class Info(val from: String, val content: String)

    /** Keeps what was sent; returns the random id that gets it back. */
    fun save(context: Context, from: String, content: String): String {
        val id = UUID.randomUUID().toString()
        prefs(context).edit {
            putString(ID, id)
            putString(CONTENT, content)
            putString(FROM, from)
        }
        return id
    }

    /** What was sent, once, if [id] is the one [save] gave for it. */
    fun take(context: Context, id: String): Info? {
        val prefs = prefs(context)
        if (id != prefs.getString(ID, null)) return null
        val content = prefs.getString(CONTENT, null)
        val from = prefs.getString(FROM, null).orEmpty()
        prefs.edit { clear() }
        return content?.let { Info(from, it) }
    }

    /** Removes what older versions left in the default preferences, which are backed up. */
    fun removeOld(context: Context) {
        val old = PreferenceManager.getDefaultSharedPreferences(context)
        if (old.contains(ID)) {
            old.edit {
                remove(ID)
                remove(CONTENT)
                remove(FROM)
            }
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
