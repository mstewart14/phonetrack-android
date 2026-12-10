package net.eneiluj.nextcloud.phonetrack.service;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.util.Log;
//import android.preference.PreferenceManager;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.preference.PreferenceManager;

import net.eneiluj.nextcloud.phonetrack.R;
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity;
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob;
import net.eneiluj.nextcloud.phonetrack.model.DBSession;
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static net.eneiluj.nextcloud.phonetrack.service.LoggerService.BROADCAST_LOCATION_UPDATED;

public class SmsListener extends BroadcastReceiver {
    private static final String TAG = SmsListener.class.getSimpleName();
    public static final String BROADCAST_LOGJOB_LIST_UPDATED = "net.eneiluj.nextcloud.phonetrack.broadcast.logjob_list_updated";

    // those static attributes are unique and accessible to any SmsListener instance
    private static Handler handler = null;
    private static final Executor BACKGROUND = Executors.newSingleThreadExecutor();
    private static Ringtone ringtone;
    private static int initialAlarmVolume = 0;

    @Override
    public void onReceive(Context context, Intent intent) {
        // only the system may deliver SMS; the receiver is also protected by BROADCAST_SMS
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
            return;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        Boolean listenToSms = prefs.getBoolean(context.getString(R.string.pref_key_sms), false);
        String keyword = prefs.getString(context.getString(R.string.pref_key_sms_keyword), "phonetrack");

        Log.d(TAG, "we received an SMS ");
        Bundle bundle = intent.getExtras();
        SmsMessage[] msgs = null;
        String msg_from = "";
        if (bundle != null && listenToSms && keyword != null && !keyword.equals("")) {
            try {
                Object[] pdus = (Object[]) bundle.get("pdus");
                msgs = new SmsMessage[pdus.length];
                String msgContent = "";
                for (int i = 0; i < msgs.length; i++) {
                    msgs[i] = SmsMessage.createFromPdu((byte[]) pdus[i]);
                    msg_from = msgs[i].getOriginatingAddress();
                    String msgBody = msgs[i].getMessageBody();
                    msgContent += msgBody;
                }

                if (LoggerService.DEBUG) {
                    Log.d(TAG, "Received message: '" + msgContent + "'");
                    Log.d(TAG, "current keyword: '" + keyword + "'");
                }
                String[] args = commandWords(msgContent, keyword);
                if (args != null) {
                    Log.d(TAG, "We received the keyword: "+keyword);
                    keywordReceived(args, msg_from, context);
                }
            } catch (Exception e) {
                Log.d(TAG, "SMS Exception caught: " + e.getMessage());
            }
        }
    }

    /**
     * The words after the keyword if the text starts with it (none for a plain location request),
     * otherwise null. The keyword may be several words; case and spacing don't matter.
     */
    static String[] commandWords(String message, String keyword) {
        String text = message.trim().replaceAll("\\s+", " ");
        String kw = keyword.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String lower = text.toLowerCase(Locale.ROOT);
        if (kw.isEmpty()) {
            return null;
        }
        if (lower.equals(kw)) {
            return new String[0];
        }
        if (lower.startsWith(kw + " ")) {
            // the command words keep their case (a job name, for one)
            return text.substring(kw.length() + 1).split(" ");
        }
        return null;
    }

    /** Job commands use the database: off the main thread, keeping the broadcast alive till done. */
    private void inBackground(Runnable work) {
        PendingResult pending = goAsync();
        BACKGROUND.execute(() -> {
            try {
                work.run();
            } catch (Exception e) {
                Log.d(TAG, "SMS command failed: " + e.getMessage());
            } finally {
                pending.finish();
            }
        });
    }

    private void keywordReceived(String[] args, String from, Context context) {
        if (args.length > 0) {
            String word1 = args[0].toLowerCase();
            // make some noise!
            if (word1.equals("alarm")) {
                int duration = 60;
                if (args.length > 1) {
                    try {
                        duration = Integer.parseInt(args[1]);
                    }
                    catch (Exception e) {
                    }
                }
                startAlarm(context, from, duration);
            }
            else if (word1.equals("startlogjobs")) {
                String logjobName = null;
                if (args.length > 1) {
                    logjobName = "";
                    for (int i=1; i < args.length; i++) {
                        logjobName += args[i] + " ";
                    }
                    logjobName = logjobName.trim();
                }
                Log.v(TAG, "LOLO '"+logjobName+"'");
                final String name = logjobName;
                inBackground(() -> startOrStopLogjobs(context, true, from, name));
            }
            else if (word1.equals("stoplogjobs")) {
                String logjobName = null;
                if (args.length > 1) {
                    logjobName = "";
                    for (int i=1; i < args.length; i++) {
                        logjobName += args[i] + " ";
                    }
                    logjobName = logjobName.trim();
                }
                final String name = logjobName;
                inBackground(() -> startOrStopLogjobs(context, false, from, name));
            }
            else if (word1.equals("createlogjob")) {
                int minTime = 10;
                if (args.length > 1) {
                    try {
                        minTime = Integer.parseInt(args[1]);
                    }
                    catch (Exception e) {
                    }
                }
                final int interval = minTime;
                inBackground(() -> createLogjob(context, from, interval));
            }
        }
        else {
            // send location information (not twice at once to the same number)
            SmsLocationWorker.request(context, from);
        }
    }

    private void startAlarm(Context context, String from, int duration) {
        SmsManager smsManager = SmsManager.getDefault();
        AudioManager am;
        am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);

        // our alarm is ringing : stop it and restore volume
        if (SmsListener.handler != null) {
            Log.d(TAG, "STOPING ALARM YO");
            SmsListener.ringtone.stop();
            am.setStreamVolume(AudioManager.STREAM_ALARM, SmsListener.initialAlarmVolume, 0);
            SmsListener.handler.removeCallbacksAndMessages(null);
            SmsListener.handler = null;

            if (ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED
            ) {
                String smsContent = context.getString(R.string.sms_alarm_stopped);
                smsManager.sendTextMessage(from, null, smsContent, null, null);
            }
        }
        // no alarm yet, save alarm volume and start it yo
        else {
            Log.d(TAG, "STARTING ALARM YO");

            SmsListener.initialAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);

            Uri alert = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alert == null) {
                // alert is null, using backup
                alert = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                if (alert == null) {
                    // alert backup is null, using 2nd backup
                    alert = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                }
            }

            SmsListener.ringtone = RingtoneManager.getRingtone(context, alert);
            SmsListener.ringtone.setStreamType(AudioManager.STREAM_ALARM);
            SmsListener.ringtone.play();

            SmsListener.handler = new Handler();
            SmsListener.handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    SmsListener.ringtone.stop();
                    am.setStreamVolume(AudioManager.STREAM_ALARM, SmsListener.initialAlarmVolume, 0);
                    SmsListener.handler = null;
                }
            }, duration*1000);

            if (ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED
            ) {
                String smsContent = context.getString(R.string.sms_alarm_started, duration);
                smsManager.sendTextMessage(from, null, smsContent, null, null);
                Log.d(TAG, "Send SMS: "+smsContent);
            }
        }
    }

    private void startOrStopLogjobs(Context context, boolean start, String from, @Nullable String logjobName) {
        SmsManager smsManager = SmsManager.getDefault();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        boolean resetOnToggle = prefs.getBoolean(context.getString(R.string.pref_key_reset_stats), false);
        PhoneTrackSQLiteOpenHelper db = PhoneTrackSQLiteOpenHelper.getInstance(context);
        List<DBLogjob> logjobs = db.getLogjobs();

        int nbLogjobToggled = 0;

        for (DBLogjob lj: logjobs) {
            if (logjobName == null || logjobName.equals(lj.getTitle())) {
                // we toggle disabled logjobs if this is the start command
                // we toggle enabled logjobs if this is NOT the start command
                if ((start && !lj.isEnabled()) ||
                        (!start && lj.isEnabled())
                ) {
                    db.toggleEnabled(lj, null, resetOnToggle);

                    // let LoggerService know
                    Intent intent = new Intent(context, LoggerService.class);
                    intent.putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true);
                    intent.putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, lj.getId());
                    context.startService(intent);

                    // update potential logjob list view
                    Intent broadcastIntent = new Intent(BROADCAST_LOCATION_UPDATED);
                    broadcastIntent.putExtra(LoggerService.BROADCAST_EXTRA_PARAM, lj.getId());
                    broadcastIntent.setPackage(context.getPackageName());
                    context.sendBroadcast(broadcastIntent);

                    nbLogjobToggled++;
                }
            }
        }
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        ) {
            String smsContent;
            if (start) {
                smsContent = context.getString(R.string.sms_logjobs_started, nbLogjobToggled);
            }
            else {
                smsContent = context.getString(R.string.sms_logjobs_stopped, nbLogjobToggled);
            }
            smsManager.sendTextMessage(from, null, smsContent, null, null);
        }
    }

    private void createLogjob(Context context, String from, int minTime) {
        Log.d(TAG, "CREATE LOGJOB YO");
        SmsManager smsManager = SmsManager.getDefault();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        boolean resetOnToggle = prefs.getBoolean(context.getString(R.string.pref_key_reset_stats), false);
        PhoneTrackSQLiteOpenHelper db = PhoneTrackSQLiteOpenHelper.getInstance(context);

        List<DBSession> sessions = db.getSessions();
        if (sessions.size() > 0) {
            DBSession s = sessions.get(0);
            DBLogjob lj = new DBLogjob(0, "sms", s.getNextURL(), s.getToken(),
                    "me", minTime, 0, 50,
                    false, false, false,
                    0, false, true, 0, null, null, false);
            long newLjId = db.addLogjob(lj);

            // let LoggerService know
            Intent intent = new Intent(context, LoggerService.class);
            intent.putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true);
            intent.putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, newLjId);
            context.startService(intent);

            // update potential logjob list view
            Intent broadcastIntent = new Intent(BROADCAST_LOGJOB_LIST_UPDATED);
            broadcastIntent.setPackage(context.getPackageName());
            context.sendBroadcast(broadcastIntent);

            String sessionName = s.getName();

            if (ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED
            ) {
                String smsContent;
                smsContent = context.getString(R.string.sms_logjob_created, minTime, sessionName);
                smsManager.sendTextMessage(from, null, smsContent, null, null);
                Log.d(TAG, "Send SMS: "+smsContent);
            }
        }
        else {
            if (ActivityCompat.checkSelfPermission(
                    context,
                    Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED
            ) {
                String smsContent;
                smsContent = context.getString(R.string.sms_logjob_creation_impossible);
                smsManager.sendTextMessage(from, null, smsContent, null, null);
                Log.d(TAG, "Send SMS: "+smsContent);
            }
        }
    }

}


