package net.eneiluj.nextcloud.phonetrack.android.jobedit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.BarAction
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.OverflowMenu
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses

/** What the editor asks of its activity. */
interface JobEditorHost {
    /** Connects to [url] and shows the result (and any certificate question). */
    fun testConnection(url: String, allowHttp: Boolean)

    /** Asks the server for a public link to the device, then offers to share it. */
    fun shareDevice(url: String, token: String, deviceName: String)

    /** Saved (or deleted): tells the logger about job [changedId] if any, and closes. */
    fun finished(changedId: Long?)

    fun toast(message: String)
}

@Composable
fun JobEditorScreen(model: JobEditorViewModel, screenTitle: String, host: JobEditorHost, onBack: () -> Unit) {
    val form = model.form
    val saved = model.saved
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var choosePreset by rememberSaveable { mutableStateOf(false) }
    var presetHint by rememberSaveable { mutableStateOf(false) }
    var importUrl by rememberSaveable { mutableStateOf(false) }
    var httpWarning by rememberSaveable { mutableStateOf(false) }

    val hintOffKey = stringResource(R.string.pref_key_preset_hint_disabled)
    val applyPreset: (Preset) -> Unit = { preset ->
        model.update { it.withPreset(preset, model.sigMotionSupported) }
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(hintOffKey, false)) presetHint = true
    }
    val httpNotAllowed = stringResource(R.string.http_not_allowed)
    val save: () -> Unit = save@{
        val f = model.form ?: return@save
        if (!f.isValid) return@save
        // HTTPS only, unless HTTP was allowed for this address (with a warning)
        if (f.hasUrl && AllowedHttpAddresses.isHttp(f.url) && !f.allowHttp) {
            host.toast(httpNotAllowed)
            return@save
        }
        scope.launch { host.finished(model.save()) }
    }

    PhoneTrackScaffold(
        title = saved?.title?.takeIf { it.isNotEmpty() } ?: screenTitle,
        subtitle = saved?.deviceName,
        onBack = onBack,
        actions = {
            BarAction(R.drawable.ic_delete_grey_24dp, stringResource(R.string.menu_delete)) {
                if (saved != null) confirmDelete = true else onBack()
            }
            if (form != null) {
                OverflowMenu { close ->
                    if (model.kind == JobKind.PHONETRACK) {
                        if (model.serverConfigured) {
                            MenuItem(stringResource(R.string.menu_share_dev_title), close) {
                                host.shareDevice(form.url, form.token, form.deviceName)
                            }
                        }
                        if (model.hasOwnSessions) {
                            MenuItem(stringResource(R.string.menu_select_session), close) { model.askForSession = true }
                        }
                        MenuItem(stringResource(R.string.menu_from_url), close) { importUrl = true }
                    }
                    presets(model.sigMotionSupported).forEach { (preset, label) ->
                        MenuItem(stringResource(label), close) { applyPreset(preset) }
                    }
                }
            }
        },
        floatingActionButton = {
            if (form != null) SaveButton(enabled = form.isValid, onClick = save)
        },
    ) { padding ->
        if (form == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@PhoneTrackScaffold
        }
        JobFields(
            form = form,
            sigMotionSupported = model.sigMotionSupported,
            onChange = model::update,
            onUrl = model::setUrl,
            onAllowHttp = { allow -> if (allow) httpWarning = true else model.update { it.copy(allowHttp = false) } },
            onTestConnection = { host.testConnection(form.url, form.allowHttp) },
            onChoosePreset = { choosePreset = true },
            modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding(),
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.confirm_delete_logjob_dialog_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        model.delete()
                        host.finished(null)
                    }
                }) { Text(stringResource(R.string.simple_yes)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.simple_no)) } },
        )
    }
    if (choosePreset) {
        ChoiceDialog(
            title = stringResource(R.string.setting_set_preset),
            choices = presets(model.sigMotionSupported).map { stringResource(it.second) },
            onChoice = { index -> choosePreset = false; applyPreset(presets(model.sigMotionSupported)[index].first) },
            onDismiss = { choosePreset = false },
        )
    }
    if (presetHint) {
        AlertDialog(
            onDismissRequest = { presetHint = false },
            icon = { Icon(painterResource(R.drawable.ic_info_outline_grey600_24dp), contentDescription = null) },
            title = { Text(stringResource(R.string.preset_hint_title)) },
            text = { Text(stringResource(R.string.preset_hint_content)) },
            confirmButton = { TextButton(onClick = { presetHint = false }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = {
                TextButton(onClick = {
                    presetHint = false
                    PreferenceManager.getDefaultSharedPreferences(context).edit { putBoolean(hintOffKey, true) }
                }) { Text(stringResource(R.string.dont_show_again)) }
            },
        )
    }
    if (model.askForSession && model.sessions.isNotEmpty()) {
        ChoiceDialog(
            title = stringResource(R.string.edit_logjob_choose_session_dialog_title),
            choices = model.sessions.map { it.name.orEmpty() },
            onChoice = { index -> model.askForSession = false; model.useSession(model.sessions[index]) },
            onDismiss = { model.askForSession = false },
        )
    }
    if (importUrl) {
        val invalid = stringResource(R.string.error_invalid_pt_url)
        ImportUrlDialog(
            onImport = { url ->
                importUrl = false
                if (!model.importLoggingUrl(url)) host.toast(invalid)
            },
            onDismiss = { importUrl = false },
        )
    }
    if (httpWarning && form != null) {
        AlertDialog(
            onDismissRequest = { httpWarning = false },
            title = { Text(stringResource(R.string.http_allow_warning_title)) },
            text = { Text(stringResource(R.string.http_allow_warning, hostOf(form.url))) },
            confirmButton = {
                TextButton(onClick = {
                    httpWarning = false
                    model.update { it.copy(allowHttp = true) }
                }) { Text(stringResource(R.string.http_allow_confirm)) }
            },
            dismissButton = { TextButton(onClick = { httpWarning = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private fun presets(sigMotionSupported: Boolean): List<Pair<Preset, Int>> = buildList {
    add(Preset.BIKE to R.string.menu_preset_bike)
    add(Preset.BIKE_LIGHT to R.string.menu_preset_bike_light)
    add(Preset.WALK to R.string.menu_preset_walk)
    add(Preset.WALK_LIGHT to R.string.menu_preset_walk_light)
    add(Preset.DRIVE to R.string.menu_preset_drive)
    add(Preset.DRIVE_LIGHT to R.string.menu_preset_drive_light)
    add(Preset.PRECISION to R.string.menu_preset_precision)
    if (sigMotionSupported) add(Preset.BATTERY to R.string.menu_preset_battery)
}

private fun hostOf(url: String): String = try {
    java.net.URL(url).let { if (it.port == -1) it.host else "${it.host}:${it.port}" }
} catch (e: Exception) {
    url
}

@Composable
private fun MenuItem(text: String, close: () -> Unit, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = { close(); onClick() })
}

/** The OK button: greyed out, and doing nothing, while a field is wrong. */
@Composable
private fun SaveButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FloatingActionButton(
        onClick = { if (enabled) onClick() },
        containerColor = if (enabled) colors.primary else colors.surfaceContainerHighest,
        contentColor = if (enabled) colors.onPrimary else colors.onSurface.copy(alpha = 0.38f),
        modifier = Modifier.testTag("save").semantics { if (!enabled) disabled() },
    ) {
        Icon(painterResource(R.drawable.ic_done_white_24dp), contentDescription = stringResource(android.R.string.ok))
    }
}

@Composable
private fun JobFields(
    form: JobForm,
    sigMotionSupported: Boolean,
    onChange: ((JobForm) -> JobForm) -> Unit,
    onUrl: (String) -> Unit,
    onAllowHttp: (Boolean) -> Unit,
    onTestConnection: () -> Unit,
    onChoosePreset: () -> Unit,
    modifier: Modifier,
) {
    val wrong = form.invalidFields()
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextRow(
            R.drawable.ic_title_grey_24dp, R.string.setting_title, R.string.setting_title_long,
            form.title, JobField.TITLE in wrong,
        ) { v -> onChange { it.copy(title = v) } }

        if (form.hasUrl) {
            val custom = form.kind == JobKind.CUSTOM
            TextRow(
                if (custom) R.drawable.ic_link_grey_24dp else R.drawable.ic_cloud_grey_24dp,
                if (custom) R.string.setting_url else R.string.setting_lj_url,
                if (custom) R.string.setting_url_long else R.string.setting_lj_url_long,
                form.url, JobField.URL in wrong, keyboard = KeyboardType.Uri, onValue = onUrl,
            )
            Column(Modifier.padding(start = 40.dp)) {
                if (AllowedHttpAddresses.isHttp(form.url)) {
                    CheckLine(stringResource(R.string.http_allow), form.allowHttp, onAllowHttp)
                }
                OutlinedButton(onClick = onTestConnection) { Text(stringResource(R.string.test_connection)) }
            }
        }

        when (form.kind) {
            JobKind.PHONETRACK -> {
                TextRow(
                    R.drawable.ic_lock_grey_24dp, R.string.setting_token, R.string.setting_token_long,
                    form.token, JobField.TOKEN in wrong,
                ) { v -> onChange { it.copy(token = v) } }
                TextRow(
                    R.drawable.ic_phone_android_grey_24dp, R.string.setting_devicename, R.string.setting_devicename_long,
                    form.deviceName, JobField.DEVICE_NAME in wrong,
                ) { v -> onChange { it.copy(deviceName = v) } }
            }
            JobKind.CUSTOM -> {
                CheckRow(R.drawable.ic_http_grey_24dp, R.string.setting_post_title, null, form.post) { v ->
                    onChange { it.copy(post = v) }
                }
                if (form.post) {
                    CheckRow(R.drawable.ic_code_grey_24dp, R.string.setting_json_title, null, form.json) { v ->
                        onChange { it.copy(json = v) }
                    }
                }
                TextRow(
                    R.drawable.ic_link_grey_24dp, R.string.setting_login, R.string.setting_login_long,
                    form.login, false,
                ) { v -> onChange { it.copy(login = v) } }
                TextRow(
                    R.drawable.ic_link_grey_24dp, R.string.setting_password, R.string.setting_password_long,
                    form.password, false, password = true,
                ) { v -> onChange { it.copy(password = v) } }
            }
            JobKind.MAPS -> Unit
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        IconRow(R.drawable.ic_settings_grey600_24dp) {
            OutlinedButton(onClick = onChoosePreset) { Text(stringResource(R.string.setting_set_preset)) }
            Summary(stringResource(R.string.setting_set_preset_summary))
        }

        if (sigMotionSupported) {
            CheckRow(
                R.drawable.ic_walk_grey_24dp, R.string.setting_significantmotion_enabled,
                R.string.setting_significantmotion_summary, form.sigMotion,
            ) { v -> onChange { it.copy(sigMotion = v) } }
        }
        NumberRow(
            R.drawable.ic_length_grey_24dp, stringResource(R.string.setting_min_distance),
            stringResource(R.string.setting_min_distance_long), form.minDistance, JobField.MIN_DISTANCE in wrong,
        ) { v -> onChange { it.copy(minDistance = v) } }
        if (form.showSigMotionInterval) {
            CheckRow(
                R.drawable.ic_timer_grey_24dp, R.string.setting_significantmotion_min_time_applied,
                R.string.setting_significantmotion_min_time_applied_summary, form.sigMotionInterval,
            ) { v -> onChange { it.copy(sigMotionInterval = v) } }
        }
        if (form.showSigMotionMixed) {
            CheckRow(
                R.drawable.ic_merge_grey_24dp, R.string.setting_significantmotion_mixed,
                R.string.setting_significantmotion_mixed_summary, form.sigMotionMixed,
            ) { v -> onChange { it.copy(sigMotionMixed = v) } }
        }
        if (form.showMinTime) {
            val range = if (form.minTimeLowest == 30) " [30, ∞]" else " [1, ∞]"
            NumberRow(
                R.drawable.ic_timer_grey_24dp,
                stringResource(if (form.minTimeIsMixed) R.string.setting_min_time_mixed else R.string.setting_min_time) + range,
                stringResource(if (form.minTimeIsMixed) R.string.setting_min_time_mixed_long else R.string.setting_min_time_long),
                form.minTime, JobField.MIN_TIME in wrong,
            ) { v -> onChange { it.copy(minTime = v) } }
        }
        NumberRow(
            R.drawable.ic_accuracy_grey_24dp, stringResource(R.string.setting_min_accuracy),
            stringResource(R.string.setting_min_accuracy_long), form.minAccuracy, JobField.MIN_ACCURACY in wrong,
        ) { v -> onChange { it.copy(minAccuracy = v) } }
        if (form.showKeepGpsOn) {
            CheckRow(
                R.drawable.ic_crosshairs_gps_grey_24dp, R.string.setting_keepgps_title,
                R.string.setting_keepgps_summary, form.keepGpsOn,
            ) { v -> onChange { it.copy(keepGpsOn = v) } }
        }
        NumberRow(
            R.drawable.ic_av_timer_grey_24dp, stringResource(R.string.setting_significantmotion_timeout),
            stringResource(R.string.setting_significantmotion_timeout_summary), form.timeout, JobField.TIMEOUT in wrong,
        ) { v -> onChange { it.copy(timeout = v) } }
        CheckRow(
            R.drawable.ic_location_off_grey_24dp, R.string.setting_skip_places,
            R.string.setting_skip_places_summary, form.skipPlaces,
        ) { v -> onChange { it.copy(skipPlaces = v) } }
    }
}

/** A row with the field's icon on the left, as on the old screens. */
@Composable
private fun IconRow(icon: Int, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Icon(
            painterResource(icon), contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp, start = 4.dp, end = 12.dp).size(24.dp),
        )
        Column(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun Summary(text: String) {
    Text(
        // like a text field's supporting text, so every explanation looks the same
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 4.dp),
    )
}

@Composable
private fun TextRow(
    icon: Int, label: Int, summary: Int, value: String, isError: Boolean,
    keyboard: KeyboardType = KeyboardType.Text, password: Boolean = false, onValue: (String) -> Unit,
) = FieldRow(icon, stringResource(label), stringResource(summary), value, isError, keyboard, password, onValue)

/** Digits only, as the old number fields allowed. */
@Composable
private fun NumberRow(icon: Int, label: String, summary: String, value: String, isError: Boolean, onValue: (String) -> Unit) =
    FieldRow(icon, label, summary, value, isError, KeyboardType.Number, false) { v ->
        if (v.length <= 9 && v.all(Char::isDigit)) onValue(v)
    }

@Composable
private fun FieldRow(
    icon: Int, label: String, summary: String, value: String, isError: Boolean,
    keyboard: KeyboardType, password: Boolean, onValue: (String) -> Unit,
) {
    IconRow(icon) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label) },
            supportingText = { Text(summary) },
            isError = isError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
            visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CheckRow(icon: Int, title: Int, summary: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
    IconRow(icon) {
        CheckLine(stringResource(title), checked, onChange)
        summary?.let { Summary(stringResource(it)) }
    }
}

/** A checkbox with its label; the whole line toggles it. */
@Composable
private fun CheckLine(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ChoiceDialog(title: String, choices: List<String>, onChoice: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn {
                itemsIndexed(choices) { index, choice ->
                    Text(
                        choice,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().clickable { onChoice(index) }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

@Composable
private fun ImportUrlDialog(onImport: (String) -> Unit, onDismiss: () -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_title_import_pt_url)) },
        text = {
            Column {
                Text(stringResource(R.string.dialog_msg_import_pt_url))
                OutlinedTextField(
                    value = url, onValueChange = { url = it }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onImport(url) }) { Text(stringResource(R.string.simple_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}
