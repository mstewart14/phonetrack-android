package net.eneiluj.nextcloud.phonetrack.util

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import java.util.concurrent.Executors

/** Logs to logcat and, when the Activity log is on, to the app's own log (Settings → Activity log). */
object SystemLogger {

    // holds only the application context
    @SuppressLint("StaticFieldLeak")
    @Volatile
    private var db: PhoneTrackSQLiteOpenHelper? = null

    /** Whether lines also go to the Activity log. */
    @Volatile
    var enabled = false

    /** Lines are written in the order they were logged, never on the caller's (often main) thread. */
    private val writer = Executors.newSingleThreadExecutor()

    fun attach(context: Context) {
        if (db == null) db = PhoneTrackSQLiteOpenHelper.getInstance(context)
    }

    private fun save(level: String, tag: String, message: String) {
        val helper = db
        if (enabled && helper != null) writer.execute { helper.addSyslog(level, tag, message) }
    }

    fun v(tag: String, message: String) {
        Log.v(tag, message)
        save("v", tag, message)
    }

    fun d(tag: String, message: String) {
        Log.d(tag, message)
        save("d", tag, message)
    }

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        save("i", tag, message)
    }

    fun w(tag: String, message: String) {
        Log.w(tag, message)
        save("w", tag, message)
    }

    fun e(tag: String, message: String) {
        Log.e(tag, message)
        save("e", tag, message)
    }

    fun wtf(tag: String, message: String) {
        Log.wtf(tag, message)
        save("f", tag, message)
    }
}
