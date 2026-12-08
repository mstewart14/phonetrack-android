package net.eneiluj.nextcloud.phonetrack.net

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity

/**
 * Background work never asks about certificates (or about plain HTTP). When an upload or sync fails because of
 * one, this posts a notification that opens [CertificateCheckActivity] for the server, which
 * connects again and shows the certificate it finds. The notification carries only the
 * server address, never a certificate, so nothing can be accepted from it.
 */
object CertificateProblems {
    private const val TAG = "CertificateProblems"
    private const val CHANNEL_ID = "certificates"

    /**
     * Reports [error] if it was caused by an untrusted certificate, or by plain HTTP to an
     * address that isn't allowed; otherwise does nothing.
     */
    @JvmStatic
    fun report(context: Context, error: Throwable?, serverUrl: String?): Boolean {
        CleartextNotAllowedException.find(error)?.let {
            notifyCleartext(context.applicationContext, it.host)
            return true
        }
        val problem = UntrustedCertificateException.find(error) ?: return false
        Log.w(TAG, problem.message ?: "untrusted certificate")
        if (serverUrl.isNullOrEmpty()) return true
        notify(context.applicationContext, problem, serverUrl)
        return true
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.cert_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        return true
    }

    /** Plain HTTP refused: opens the job list, where the job shows the same error. */
    private fun notifyCleartext(context: Context, host: String) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, LogjobsListViewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_https_grey_24dp)
            .setContentTitle(context.getString(R.string.http_notification_title, host))
            .setContentText(context.getString(R.string.http_notification_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.http_notification_text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify("http:$host", NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't post the HTTP notification", e)
        }
    }

    private fun notify(context: Context, problem: UntrustedCertificateException, serverUrl: String) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context,
            problem.host.hashCode(),
            CertificateCheckActivity.intent(context, serverUrl),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = when (problem.reason) {
            UntrustedCertificateException.Reason.UNKNOWN -> R.string.cert_notification_unknown
            UntrustedCertificateException.Reason.CHANGED -> R.string.cert_notification_changed
            UntrustedCertificateException.Reason.NOT_VALID_NOW -> R.string.cert_notification_not_valid
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_https_grey_24dp)
            .setContentTitle(context.getString(title, problem.host))
            .setContentText(context.getString(R.string.cert_notification_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            // one notification per host, replaced rather than repeated on every retry
            NotificationManagerCompat.from(context).notify(problem.host, NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't post the certificate notification", e)
        }
    }

    @JvmStatic
    fun cancel(context: Context, host: String) {
        NotificationManagerCompat.from(context).cancel(TrustedCertificates.normalizeHost(host), NOTIFICATION_ID)
        NotificationManagerCompat.from(context).cancel(host, NOTIFICATION_ID)
    }

    private const val NOTIFICATION_ID = 7301
}
