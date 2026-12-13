package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

/** Adds (typed or picked from the contacts) and removes the numbers that can always send commands. */
@Composable
internal fun AllowedNumbersDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var numbers by rememberSaveable { mutableStateOf(SmsSenders.allowedNumbers(context)) }
    var names by rememberSaveable { mutableStateOf(namesOf(context, numbers)) }
    var entry by rememberSaveable { mutableStateOf("") }
    val save = { list: List<String> ->
        SmsSenders.setAllowedNumbers(context, list)
        numbers = list
        names = namesOf(context, list)
    }
    // picked contacts with several numbers: which of them to allow
    // an ArrayList underneath, so it can be saved
    var choosing by rememberSaveable { mutableStateOf<List<PickedNumber>?>(null) }
    val add = { picked: List<PickedNumber> ->
        for (it in picked) SmsSenders.addPicked(context, it.number, it.name)
        numbers = SmsSenders.allowedNumbers(context)
        names = namesOf(context, numbers)
    }
    // the system's picker hands over only what was picked: no contacts permission needed
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch {
            val picked = withContext(Dispatchers.IO) { ContactPicker.read(context, uri) }
            when {
                picked.isNullOrEmpty() -> Toast.makeText(context, R.string.settings_sms_allowed_pick_failed, Toast.LENGTH_LONG).show()
                ContactPicker.needsChoice(picked) -> choosing = ArrayList(picked)
                else -> add(picked)
            }
        }
    }
    choosing?.let { picked ->
        ChooseNumbersDialog(picked, onDismiss = { choosing = null }) { chosen ->
            choosing = null
            add(chosen)
        }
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
                        val name = names[number]
                        Column(Modifier.weight(1f)) {
                            name?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            Text(
                                number,
                                style = if (name == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                                color = if (name == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val remove = stringResource(R.string.settings_sms_allowed_remove, name ?: number)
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
                OutlinedButton(
                    onClick = {
                        try {
                            pick.launch(ContactPicker.intent())
                        } catch (e: ActivityNotFoundException) {
                            Toast.makeText(context, R.string.settings_sms_allowed_no_picker, Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("pick-contact"),
                ) {
                    Icon(painterResource(R.drawable.ic_account_circle_grey_24dp), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_sms_allowed_pick))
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

/** The contact names of the listed numbers that have one (a HashMap, so the dialog can save it). */
private fun namesOf(context: Context, numbers: List<String>): Map<String, String> =
    numbers.mapNotNull { number -> SmsSenders.nameOf(context, number)?.let { number to it } }.toMap(HashMap())

/** Picked contacts came with several numbers: all ticked, the user unticks those not to allow. */
@Composable
private fun ChooseNumbersDialog(picked: List<PickedNumber>, onDismiss: () -> Unit, onAdd: (List<PickedNumber>) -> Unit) {
    var unticked by rememberSaveable { mutableStateOf(emptySet<Int>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_sms_allowed_choose_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_sms_allowed_choose_message))
                Spacer(Modifier.height(8.dp))
                picked.forEachIndexed { index, number ->
                    val ticked = index !in unticked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = ticked, role = Role.Checkbox) {
                                unticked = if (it) unticked - index else unticked + index
                            }
                            .padding(vertical = 4.dp)
                            .testTag("choose-$index"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = ticked, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            number.name?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            Text(number.number, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(picked.filterIndexed { index, _ -> index !in unticked }) }, enabled = unticked.size < picked.size) {
                Text(stringResource(R.string.settings_sms_allowed_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}
