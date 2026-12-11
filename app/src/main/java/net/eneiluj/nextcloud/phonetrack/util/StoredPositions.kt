package net.eneiluj.nextcloud.phonetrack.util

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper

/**
 * How many positions stay on the phone once they're sent (Settings → Positions kept per job):
 * each job's newest ones. Those not sent yet always stay.
 */
object StoredPositions {
    private const val TAG = "StoredPositions"
    private const val LAST_TRIM = "lastPositionTrim"
    private const val TRIM_INTERVAL_MS = 3_600_000L

    const val DEFAULT_LIMIT = 10_000
    const val MAX_LIMIT = 1_000_000

    /** About what one takes in the database. */
    private const val BYTES_EACH = 92L

    fun bytes(positions: Int): Long = positions * BYTES_EACH

    /** The number typed in the settings, or null if it isn't one that can be used. */
    fun parse(text: String): Int? = text.takeIf { t -> t.all { it in '0'..'9' } }?.toIntOrNull()?.takeIf { it <= MAX_LIMIT }

    fun limit(context: Context): Int =
        prefs(context).getString(context.getString(R.string.pref_key_stored_positions), null)?.let(::parse) ?: DEFAULT_LIMIT

    /** Deletes what's over the limit, once an hour at most. */
    @WorkerThread
    fun trimIfDue(context: Context, db: PhoneTrackSQLiteOpenHelper, now: Long = System.currentTimeMillis()) {
        val sinceLast = now - prefs(context).getLong(LAST_TRIM, 0)
        // a negative time: the clock was set back
        if (sinceLast in 0 until TRIM_INTERVAL_MS) return
        prefs(context).edit { putLong(LAST_TRIM, now) }
        val deleted = db.trimSentLocations(limit(context))
        if (deleted > 0) Log.d(TAG, "deleted $deleted sent positions over the limit")
    }

    /** The limit was changed: deletes what's over it and gives the space back. */
    @WorkerThread
    fun trimNow(context: Context, db: PhoneTrackSQLiteOpenHelper) {
        if (db.trimSentLocations(limit(context)) > 0) db.compact()
    }

    private fun prefs(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
}
