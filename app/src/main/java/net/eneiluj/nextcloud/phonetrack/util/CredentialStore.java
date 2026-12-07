package net.eneiluj.nextcloud.phonetrack.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity;

/**
 * Keeps the Nextcloud login password in its own preferences file, which is
 * excluded from Android backups and device transfers (see
 * res/xml/backup_rules.xml and res/xml/data_extraction_rules.xml).
 *
 * The password used to live in the default preferences file together with
 * ordinary settings; it is moved here when the app starts (see util/PhoneTrack).
 */
public final class CredentialStore {

    /** Must match the file name excluded in the backup rules. */
    static final String PREFS_NAME = "credentials";

    private CredentialStore() {
    }

    public static String getPassword(Context context) {
        return prefs(context).getString(SettingsActivity.SETTINGS_PASSWORD, SettingsActivity.DEFAULT_SETTINGS);
    }

    public static void setPassword(Context context, String password) {
        prefs(context).edit().putString(SettingsActivity.SETTINGS_PASSWORD, password).apply();
    }

    /** Moves a password still in the default preferences into the credentials file. */
    public static void migrate(Context context) {
        prefs(context);
    }

    private static synchronized SharedPreferences prefs(Context context) {
        Context appContext = context.getApplicationContext();
        SharedPreferences credentials = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        SharedPreferences defaults = PreferenceManager.getDefaultSharedPreferences(appContext);
        if (defaults.contains(SettingsActivity.SETTINGS_PASSWORD)) {
            String old = defaults.getString(SettingsActivity.SETTINGS_PASSWORD, SettingsActivity.DEFAULT_SETTINGS);
            // commit, not apply: the old copy must not be removed before the new one is saved
            credentials.edit().putString(SettingsActivity.SETTINGS_PASSWORD, old).commit();
            defaults.edit().remove(SettingsActivity.SETTINGS_PASSWORD).commit();
        }
        return credentials;
    }
}
