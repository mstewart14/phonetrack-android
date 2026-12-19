package net.eneiluj.nextcloud.phonetrack.android.activity

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.service.SmsAlarm

/**
 * A big Stop button for the SMS alarm. It shows over the lock screen, so the phone needn't be
 * unlocked, and closes when the alarm ends.
 */
class SmsAlarmActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // newer versions go by the manifest
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        stopIfAsked(intent)
        if (!SmsAlarm.isRinging) {
            finish()
            return
        }
        lifecycleScope.launch {
            SmsAlarm.ringing.first { !it }
            finish()
        }
        setContent {
            PhoneTrackTheme {
                SmsAlarmScreen(onStop = { SmsAlarm.stop(this) })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        stopIfAsked(intent)
    }

    private fun stopIfAsked(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_STOP, false)) SmsAlarm.stop(this)
    }

    companion object {
        private const val EXTRA_STOP = "stop"

        /** Opens the screen; with [stop], stops the alarm straight away instead. */
        fun intent(context: Context, stop: Boolean): Intent = Intent(context, SmsAlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_STOP, stop)
    }
}

@Composable
fun SmsAlarmScreen(onStop: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(48.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.sms_alarm_notification),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)) {
                Text(stringResource(R.string.sms_alarm_stop), style = MaterialTheme.typography.displaySmall)
            }
        }
    }
}
