package net.eneiluj.nextcloud.phonetrack.util;

import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses;
import net.eneiluj.nextcloud.phonetrack.net.LegacyTrustStore;
import net.eneiluj.nextcloud.phonetrack.R;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
//import android.preference.PreferenceManager;
import androidx.preference.PreferenceManager;
import androidx.appcompat.app.AppCompatDelegate;

public class PhoneTrack extends Application {
    private static final String DARK_THEME = "darkTheme";

    @Override
    public void onCreate() {
        setAppTheme(getAppTheme(getApplicationContext()));
        super.onCreate();
        // the activity log stays on (or off) across restarts
        SystemLogger.setEnabled(PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(getString(R.string.pref_key_syslog_enabled), false));
        // move a password left in the default preferences out of backups,
        // even if it's never read again (e.g. when using the Nextcloud Files account)
        CredentialStore.migrate(getApplicationContext());
        // certificates accepted with cert4android move to the new per-host pins (once)
        LegacyTrustStore.migrate(getApplicationContext());
        // HTTPS only: load the addresses allowed to use plain HTTP (see SupportUtil)
        AllowedHttpAddresses.get(getApplicationContext());
        SystemLogger.getDb(getApplicationContext());
    }

    public static void setAppTheme(Boolean darkTheme) {
        if (darkTheme) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        }
    }

    public static boolean getAppTheme(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(DARK_THEME, false);
    }
}
