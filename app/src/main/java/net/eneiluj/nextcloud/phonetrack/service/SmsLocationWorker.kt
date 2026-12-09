package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.CancellationSignal
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import androidx.preference.PreferenceManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.roundToLong

/**
 * Answers a text asking where the phone is: gets a GPS position (within two minutes, accurate to
 * 50 m if it can) and texts it back with the battery level, then shows a notification saying so.
 * One request per phone number at a time; another text while it runs is ignored.
 */
class SmsLocationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val from = inputData.getString(KEY_FROM) ?: ""
    private val fromName by lazy { contactName(from) ?: from }

    override suspend fun doWork(): Result {
        if (from.isEmpty()) return Result.success()
        Log.d(TAG, "answering a location request")
        val context = applicationContext
        val locationManager = context.getSystemService(LocationManager::class.java)
        when {
            !hasLocationPermission() -> fail(
                context.getString(R.string.sms_failure_permission_sms),
                context.getString(R.string.sms_failure_permission_notification, fromName),
            )
            !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> fail(
                context.getString(R.string.sms_failure_provider_sms),
                context.getString(R.string.sms_failure_provider_notification, fromName),
            )
            else -> {
                val location = withTimeoutOrNull(TIMEOUT_SECONDS * 1000L) { accurateLocation(locationManager) }
                if (location == null) {
                    Log.d(TAG, "no position within $TIMEOUT_SECONDS s")
                    fail(
                        context.getString(R.string.sms_failure_timeout_sms, TIMEOUT_SECONDS),
                        context.getString(R.string.sms_failure_timeout_notification, TIMEOUT_SECONDS, fromName),
                    )
                } else {
                    sendPosition(location)
                }
            }
        }
        return Result.success()
    }

    /** A GPS fix accurate to 50 m, or the 60th one if none is. */
    private suspend fun accurateLocation(locationManager: LocationManager): Location {
        var tries = 0
        while (true) {
            val location = gpsFix(locationManager)
            if (location == null) {
                delay(1000) // the GPS gave up for now; don't ask again in a tight loop
                continue
            }
            tries++
            if (!location.hasAccuracy() || location.accuracy <= 50 || tries >= 60) return location
            Log.d(TAG, "accuracy ${location.accuracy} m, trying again")
        }
    }

    /** One fresh GPS fix, or null if the GPS gave up. */
    @Suppress("MissingPermission") // checked in doWork
    private suspend fun gpsFix(locationManager: LocationManager): Location? = suspendCancellableCoroutine { cont ->
        val cancel = CancellationSignal()
        cont.invokeOnCancellation { cancel.cancel() }
        LocationManagerCompat.getCurrentLocation(
            locationManager, LocationManager.GPS_PROVIDER, cancel, ContextCompat.getMainExecutor(applicationContext),
        ) { cont.resume(it) }
    }

    /** Three texts (details, geo: link, OpenStreetMap link) a second apart, then a notification. */
    private suspend fun sendPosition(location: Location) {
        val context = applicationContext
        val lat = String.format(Locale.ENGLISH, "%.7f", location.latitude)
        val lon = String.format(Locale.ENGLISH, "%.7f", location.longitude)
        val details = buildString {
            append("* ").append(context.getString(R.string.popup_battery_value, batteryLevel()))
            if (location.hasAltitude()) append("\n* ").append(context.getString(R.string.popup_altitude_value, location.altitude))
            if (location.hasAccuracy()) append("\n* ").append(context.getString(R.string.popup_accuracy_value, location.accuracy))
            if (location.hasSpeed()) append("\n* ").append(context.getString(R.string.popup_speed_value, location.speed * 3.6))
            if (location.hasBearing()) append("\n* ").append(context.getString(R.string.sms_bearing_value, location.bearing))
        }
        val geo = "\n* " + context.getString(R.string.sms_geo_link) + ":\ngeo:$lat,$lon?z=14\n"
        val osm = "* " + context.getString(R.string.sms_osm_link) +
            ":\nhttps://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=14/$lat/$lon"
        if (!text(details)) return
        delay(1000)
        text(geo)
        delay(1000)
        text(osm)
        notifySent("$details\n$geo\n$osm", context.getString(R.string.sms_position_notification, fromName))
    }

    /** Texts why there's no position, with the battery level. */
    private fun fail(sms: String, notification: String) {
        val content = sms + "\n\n* " + applicationContext.getString(R.string.popup_battery_value, batteryLevel())
        if (text(content)) notifySent(content, notification)
    }

    private fun text(content: String): Boolean {
        val context = applicationContext
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "no permission to send texts")
            return false
        }
        val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        }
        smsManager.sendTextMessage(from, null, content, null, null)
        return true
    }

    private fun hasLocationPermission(): Boolean {
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        return needed.all { ContextCompat.checkSelfPermission(applicationContext, it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun batteryLevel(): Double {
        val battery = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0.0
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level == -1 || scale == -1) return 0.0
        return (level * 10000.0 / scale).roundToLong() / 100.0
    }

    /** The contact's name for a number, if the app may read contacts and there is one. */
    private fun contactName(number: String): String? {
        val context = applicationContext
        if (number.isEmpty() ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }

    /** A notification that opens the job list with what was texted. */
    private fun notifySent(smsContent: String, notificationContent: String) {
        val context = applicationContext
        // The dialog content stays inside the app; the intent only carries a random id,
        // so other apps can't open the list screen with a dialog text of their choice.
        val smsInfoId = UUID.randomUUID().toString()
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putString(LogjobsListViewActivity.PREF_SMSINFO_ID, smsInfoId)
            putString(LogjobsListViewActivity.PREF_SMSINFO_CONTENT, smsContent)
            putString(LogjobsListViewActivity.PREF_SMSINFO_FROM, fromName)
        }
        val open = Intent(context, LogjobsListViewActivity::class.java)
            .putExtra(LogjobsListViewActivity.PARAM_SMSINFO_ID, smsInfoId)
        val channel = CHANNEL_ID.toString()
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, context.getString(R.string.app_name), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notify_24dp)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(notificationContent)
            .setContentIntent(
                PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
            )
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(nextNotificationId++, notification)
        } catch (e: SecurityException) {
            Log.d(TAG, "no permission to show notifications")
        }
    }

    companion object {
        private const val TAG = "SmsLocationWorker"
        private const val KEY_FROM = "from"
        private const val TIMEOUT_SECONDS = 120
        private const val CHANNEL_ID = 11111
        private var nextNotificationId = 1526756641

        /** Answers a location request from this number, unless one from it is already being answered. */
        @JvmStatic
        fun request(context: Context, from: String) {
            val request = OneTimeWorkRequestBuilder<SmsLocationWorker>().setInputData(workDataOf(KEY_FROM to from))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // straight away, not when the system next runs background work (older versions would
                // need a notification of their own for this; they don't defer it as much anyway)
                request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager.getInstance(context).enqueueUniqueWork("sms-location-$from", ExistingWorkPolicy.KEEP, request.build())
        }
    }
}
