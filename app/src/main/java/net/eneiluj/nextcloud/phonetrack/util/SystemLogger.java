package net.eneiluj.nextcloud.phonetrack.util;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import net.eneiluj.nextcloud.phonetrack.android.activity.SyslogManagerActivity;
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class SystemLogger {
    private static PhoneTrackSQLiteOpenHelper db = null;
    private static boolean enabled = false;
    /** Lines are written in the order they were logged, never on the caller's (often main) thread. */
    private static final Executor writer = Executors.newSingleThreadExecutor();

    /** Adds a line to the Activity log, when it's on. */
    private static void save(String level, String tag, String message) {
        PhoneTrackSQLiteOpenHelper helper = db;
        if (enabled && helper != null) {
            writer.execute(() -> helper.addSyslog(level, tag, message));
        }
    }

    public static void setEnabled(boolean newEnabled) {
        enabled = newEnabled;
    }

    public static boolean getEnabled() {
        return enabled;
    }

    public static void getDb(Context context) {
        if (db == null) {
            db = PhoneTrackSQLiteOpenHelper.getInstance(context);
        }
    }

    public static void v(String tag, String message) {
        Log.v(tag, message);
        save("v", tag, message);
    }

    public static void d(String tag, String message) {
        Log.d(tag, message);
        save("d", tag, message);
    }

    public static void i(String tag, String message) {
        Log.i(tag, message);
        save("i", tag, message);
    }

    public static void w(String tag, String message) {
        Log.w(tag, message);
        save("w", tag, message);
    }

    public static void e(String tag, String message) {
        Log.e(tag, message);
        save("e", tag, message);
    }

    public static void wtf(String tag, String message) {
        Log.wtf(tag, message);
        save("f", tag, message);
    }
}
