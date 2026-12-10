package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.service.SmsListener
import net.eneiluj.nextcloud.phonetrack.service.SmsSenders

/** The SMS commands, with a button that opens the messaging app with them filled in. */
@Composable
internal fun SmsHelpDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = SmsListener.helpText(context, SmsListener.keywordOf(context))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_sms_help_title)) },
        text = {
            Text(text, Modifier.verticalScroll(rememberScrollState()).testTag("sms-help"))
        },
        confirmButton = {
            TextButton(onClick = {
                // the messaging app asks who to send it to
                val send = Intent(Intent.ACTION_SENDTO, "smsto:".toUri()).putExtra("sms_body", text)
                try {
                    context.startActivity(send)
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                }
            }) { Text(stringResource(R.string.settings_sms_help_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_ok)) } },
    )
}

/** Adds and removes the numbers that can always send commands. */
@Composable
internal fun AllowedNumbersDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var numbers by rememberSaveable { mutableStateOf(SmsSenders.allowedNumbers(context)) }
    var entry by rememberSaveable { mutableStateOf("") }
    val save = { list: List<String> ->
        numbers = list
        SmsSenders.setAllowedNumbers(context, list)
    }
    val candidate = entry.trim()
    val canAdd = candidate.any { it.isDigit() } && numbers.none { SmsSenders.sameNumber(context, it, candidate) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_sms_allowed_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_sms_allowed_message))
                for (number in numbers) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(number, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        val remove = stringResource(R.string.settings_sms_allowed_remove, number)
                        IconButton(onClick = { save(numbers - number) }) {
                            Icon(painterResource(R.drawable.ic_delete_grey_24dp), contentDescription = remove)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = entry,
                        onValueChange = { entry = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.settings_sms_allowed_add_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.weight(1f).testTag("allowed-number"),
                    )
                    TextButton(onClick = {
                        save(numbers + candidate)
                        entry = ""
                    }, enabled = canAdd) { Text(stringResource(R.string.settings_sms_allowed_add)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_ok)) } },
    )
}

/** The choices for who can send commands, in order, with their names. */
internal val SMS_SENDER_MODES = listOf(
    SmsSenders.Mode.ANYONE to R.string.settings_sms_senders_anyone,
    SmsSenders.Mode.CONTACTS to R.string.settings_sms_senders_contacts,
    SmsSenders.Mode.ALLOWED to R.string.settings_sms_senders_allowed,
)

