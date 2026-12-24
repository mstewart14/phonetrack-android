package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.Context
import android.content.SharedPreferences
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.map.MapImages
import net.eneiluj.nextcloud.phonetrack.android.map.MarkerDetail
import net.eneiluj.nextcloud.phonetrack.android.ui.ColorPicker
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.service.JumpLimits
import net.eneiluj.nextcloud.phonetrack.service.SmsSenders
import net.eneiluj.nextcloud.phonetrack.service.UploadWorker
import net.eneiluj.nextcloud.phonetrack.util.StoredPositions
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil

/** What the settings screen asks of its activity: other screens, files, and telling the logger. */
interface SettingsHost {
    fun openAccount()
    fun openActivityLog()
    fun importMapFile()
    fun deleteMapFile()
    fun requestSmsPermissions()
    /** Lets the user change whether Android's battery optimisation applies to the app. */
    fun changeBatteryOptimization()
    /** The location providers setting changed to [value]. */
    fun providersChanged(value: String)
    fun themeChanged(dark: Boolean)
    fun colorChanged()
    /** Respecting power saving or offline mode was switched: enabled jobs re-apply it. */
    fun freezeRulesChanged()
    /** When positions are sent changed: those waiting follow the new rules. */
    fun uploadRulesChanged()
}

/**
 * The app's settings, read from and written to the default shared preferences. Reads follow
 * changes made elsewhere (an SMS permission refused, the server's colour arriving).
 */
class SettingsPrefs(private val prefs: SharedPreferences) : SharedPreferences.OnSharedPreferenceChangeListener {
    private val changes = mutableIntStateOf(0)

    fun bool(key: String, default: Boolean = false): Boolean { changes.intValue; return prefs.getBoolean(key, default) }
    fun string(key: String, default: String): String { changes.intValue; return prefs.getString(key, default) ?: default }
    fun int(key: String, default: Int): Int {
        changes.intValue
        return try { prefs.getInt(key, default) } catch (e: ClassCastException) { default }
    }

    fun set(key: String, value: Boolean) = prefs.edit { putBoolean(key, value) }
    fun set(key: String, value: String) = prefs.edit { putString(key, value) }
    fun set(key: String, value: Int) = prefs.edit { putInt(key, value) }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        changes.intValue++
    }

    fun listen() = prefs.registerOnSharedPreferenceChangeListener(this)
    fun stopListening() = prefs.unregisterOnSharedPreferenceChangeListener(this)

    companion object {
        /**
         * The old settings screen stored its defaults the first time it opened; "use server
         * colour" is the one whose stored default (on) differs from what its readers assume.
         */
        fun storeDefaults(context: Context) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val key = context.getString(R.string.pref_key_use_server_color)
            if (!prefs.contains(key)) prefs.edit { putBoolean(key, true) }
        }
    }
}

@Composable
private fun rememberSettingsPrefs(): SettingsPrefs {
    val context = LocalContext.current
    val prefs = remember(context) { SettingsPrefs(PreferenceManager.getDefaultSharedPreferences(context)) }
    DisposableEffect(prefs) {
        prefs.listen()
        onDispose { prefs.stopListening() }
    }
    return prefs
}

/** The providers setting's values ("1" to "3") and their names, in order. */
val PROVIDERS = listOf("1" to R.string.providers_gps, "2" to R.string.providers_network, "3" to R.string.providers_gps_network)

/** A number of points to group before sending: digits only, at most six. */
fun isValidGroupSync(text: String) = text.isNotEmpty() && text.length <= 6 && text.all { it.isDigit() }

fun isValidSmsKeyword(text: String) = text.isNotBlank()

@Composable
fun SettingsScreen(host: SettingsHost, onBack: () -> Unit, onOpenCertificates: () -> Unit, onOpenPlaces: () -> Unit = {}) {
    val prefs = rememberSettingsPrefs()
    val resources = LocalResources.current
    fun key(id: Int) = resources.getString(id)
    val defaultColor = colorResource(R.color.primary).toArgb()

    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // checked again on return from the permission dialog or the system settings
    var canReadContacts by remember { mutableStateOf(SmsSenders.canReadContacts(context)) }
    var unrestricted by remember { mutableStateOf(SupportUtil.isIgnoringBatteryOptimizations(context)) }
    LifecycleResumeEffect(Unit) {
        canReadContacts = SmsSenders.canReadContacts(context)
        unrestricted = SupportUtil.isIgnoringBatteryOptimizations(context)
        onPauseOrDispose {}
    }

    // how many positions the phone holds; counted again when the limit changes
    var storedPositions by remember { mutableStateOf<Int?>(null) }
    var limitChanged by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(limitChanged) {
        storedPositions = withContext(Dispatchers.IO) {
            val db = PhoneTrackSQLiteOpenHelper.getInstance(context)
            if (limitChanged > 0) StoredPositions.trimNow(context, db)
            db.locationCount
        }
    }

    val places by remember { PhoneTrackSQLiteOpenHelper.getInstance(context).watchPlaces() }.collectAsState(initial = emptyList())

    val scope = rememberCoroutineScope()
    var mapImages by remember { mutableStateOf(emptyList<MapImages.Stored>()) }
    // the layers whose images are being removed, which can take a few seconds
    var clearing by remember { mutableStateOf(emptySet<String>()) }
    /** Does [change] to the map images (of layer [source]), then looks again at what's stored. */
    fun changeMapImages(source: String? = null, change: () -> Unit) {
        if (source != null) clearing += source
        scope.launch {
            mapImages = withContext(Dispatchers.IO) {
                change()
                MapImages.stored(context)
            }
            if (source != null) clearing -= source
        }
    }
    LaunchedEffect(Unit) { changeMapImages {} }

    PhoneTrackScaffold(title = stringResource(R.string.action_settings), onBack = onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            Category(R.string.settings_network_category)
            ActionRow(R.drawable.ic_account_circle_grey_24dp, stringResource(R.string.settings_server_settings), onClick = host::openAccount)
            ActionRow(R.drawable.ic_https_grey_24dp, stringResource(R.string.settings_cert_category), onClick = onOpenCertificates)

            Category(R.string.settings_logging_category)
            val providers = prefs.string(key(R.string.pref_key_providers), "1")
            ActionRow(
                R.drawable.ic_crosshairs_gps_grey_24dp,
                stringResource(R.string.settings_providers_title),
                PROVIDERS.firstOrNull { it.first == providers }?.let { stringResource(it.second) },
            ) { dialog = DIALOG_PROVIDERS }
            ActionRow(
                R.drawable.ic_location_off_grey_24dp, stringResource(R.string.private_places_title),
                if (places.isEmpty()) stringResource(R.string.private_places_none) else places.joinToString(", ") { it.name },
                onClick = onOpenPlaces,
            )
            SwitchRow(prefs, key(R.string.pref_key_jump_filter), R.drawable.ic_directions_grey_24dp,
                R.string.settings_jump_filter_title, R.string.settings_jump_filter_summary, default = true)
            val checkJumps = prefs.bool(key(R.string.pref_key_jump_filter), true)
            val maxKmh = JumpLimits.parse(prefs.string(key(R.string.pref_key_jump_max_speed), ""), JumpLimits.KMH_RANGE) ?: JumpLimits.DEFAULT_MAX_KMH
            ActionRow(null, stringResource(R.string.settings_jump_max_speed_title), stringResource(R.string.settings_jump_max_speed_value, maxKmh),
                enabled = checkJumps) { dialog = DIALOG_JUMP_MAX_SPEED }
            val maxAcceleration = JumpLimits.parse(prefs.string(key(R.string.pref_key_jump_max_acceleration), ""), JumpLimits.ACCELERATION_RANGE)
                ?: JumpLimits.DEFAULT_MAX_ACCELERATION
            ActionRow(null, stringResource(R.string.settings_jump_max_acceleration_title),
                stringResource(R.string.settings_jump_max_acceleration_value, maxAcceleration),
                enabled = checkJumps) { dialog = DIALOG_JUMP_MAX_ACCELERATION }
            SwitchRow(prefs, key(R.string.pref_key_autostart), R.drawable.ic_power_grey_24dp, R.string.pref_autostart_title, R.string.pref_autostart_summary)
            SwitchRow(prefs, key(R.string.pref_key_shownbsynced), R.drawable.ic_filter_3_grey_24dp, R.string.pref_shownbsynced_title, R.string.pref_shownbsynced_summary)
            SwitchRow(prefs, key(R.string.pref_key_notification_importance), R.drawable.ic_notifications_grey_24dp,
                R.string.settings_notification_importance_title, R.string.settings_notification_importance_subtitle)
            SwitchRow(prefs, key(R.string.pref_key_reset_stats), R.drawable.ic_sync_grey_24dp, R.string.settings_reset_stats, R.string.settings_reset_stats_subtitle)
            val kept = StoredPositions.parse(prefs.string(key(R.string.pref_key_stored_positions), "")) ?: StoredPositions.DEFAULT_LIMIT
            ActionRow(
                R.drawable.ic_save_grey_24dp, stringResource(R.string.settings_stored_positions_title),
                stringResource(R.string.settings_stored_positions_summary, kept) + storedPositions?.let {
                    "\n" + stringResource(R.string.settings_stored_positions_used, it, fileSize(context, StoredPositions.bytes(it)))
                }.orEmpty(),
            ) { dialog = DIALOG_STORED_POSITIONS }

            Category(R.string.settings_theming_category)
            val dark = prefs.bool(key(R.string.pref_key_theme))
            ToggleRow(
                if (dark) R.drawable.ic_brightness_2_grey_24dp else R.drawable.ic_sunny_grey_24dp,
                stringResource(R.string.settings_theme_title),
                stringResource(if (dark) R.string.pref_value_theme_dark else R.string.pref_value_theme_light),
                dark,
            ) {
                prefs.set(key(R.string.pref_key_theme), it)
                host.themeChanged(it)
            }
            val serverColor = prefs.bool(key(R.string.pref_key_use_server_color), true)
            SwitchRow(prefs, key(R.string.pref_key_use_server_color), R.drawable.ic_palette_grey_24dp,
                R.string.settings_use_server_color_title, R.string.settings_use_server_color_subtitle, default = true)
            if (!serverColor) {
                val color = prefs.int(key(R.string.pref_key_color), defaultColor)
                ActionRow(R.drawable.ic_palette_grey_24dp, stringResource(R.string.settings_color_title), stringResource(R.string.settings_color_summary),
                    trailing = { Box(Modifier.size(32.dp).clip(CircleShape).background(Color(color))) },
                ) { dialog = DIALOG_COLOR }
            }

            Category(R.string.settings_sms_category)
            val sms = prefs.bool(key(R.string.pref_key_sms))
            ToggleRow(
                R.drawable.ic_sms_grey_24dp, stringResource(R.string.settings_sms), stringResource(R.string.settings_sms_subtitle), sms,
                onLongClick = { dialog = DIALOG_SMS_HELP },
            ) {
                prefs.set(key(R.string.pref_key_sms), it)
                if (it) host.requestSmsPermissions()
            }
            if (sms) {
                ActionRow(R.drawable.ic_key_grey_24dp, stringResource(R.string.settings_sms_keyword_title),
                    prefs.string(key(R.string.pref_key_sms_keyword), "phonetrack")) { dialog = DIALOG_KEYWORD }
                val mode = SmsSenders.Mode.of(prefs.string(key(R.string.pref_key_sms_senders), SmsSenders.Mode.CONTACTS.value))
                val modeName = stringResource(SMS_SENDER_MODES.first { it.first == mode }.second)
                ActionRow(R.drawable.ic_group_work_grey_24dp, stringResource(R.string.settings_sms_senders_title), modeName) {
                    dialog = DIALOG_SMS_SENDERS
                }
                if (mode == SmsSenders.Mode.CONTACTS && !canReadContacts) {
                    ActionRow(null, stringResource(R.string.settings_sms_senders_no_contacts), onClick = host::requestSmsPermissions)
                }
                if (mode != SmsSenders.Mode.ANYONE) {
                    prefs.string(key(R.string.pref_key_sms_allowed_numbers), "") // follow changes
                    val allowed = SmsSenders.allowedNumbers(context)
                    ActionRow(null, stringResource(R.string.settings_sms_allowed_title),
                        if (allowed.isEmpty()) stringResource(R.string.settings_sms_allowed_none) else allowed.joinToString(", ") { SmsSenders.label(context, it) }) {
                        dialog = DIALOG_SMS_ALLOWED
                    }
                }
                SwitchRow(prefs, key(R.string.pref_key_sms_alarm_stop), R.drawable.ic_notifications_grey_24dp,
                    R.string.settings_sms_alarm_stop_title, R.string.settings_sms_alarm_stop_subtitle, default = true)
            }
            ActionRow(R.drawable.ic_info_outline_grey600_24dp, stringResource(R.string.settings_sms_help_title),
                stringResource(R.string.settings_sms_help_summary)) { dialog = DIALOG_SMS_HELP }

            Category(R.string.settings_saving_category)
            SwitchRow(prefs, key(R.string.pref_key_power_saving_awareness), R.drawable.ic_power_plug_grey_24dp,
                R.string.settings_power_saving_awareness_title, R.string.settings_power_saving_awareness_subtitle) { host.freezeRulesChanged() }
            SwitchRow(prefs, key(R.string.pref_key_offline_mode_awareness), R.drawable.ic_airplanemode_inactive_grey_24dp,
                R.string.settings_offline_mode_awareness_title, R.string.settings_offline_mode_awareness_subtitle) { host.freezeRulesChanged() }
            ActionRow(R.drawable.ic_group_work_grey_24dp, stringResource(R.string.settings_group_sync_title),
                prefs.string(key(R.string.pref_key_group_sync), "0")) { dialog = DIALOG_GROUP_SYNC }
            val maxWait = prefs.string(key(R.string.pref_key_group_sync_max_wait), UploadWorker.DEFAULT_MAX_WAIT_MINUTES.toString()).toIntOrNull() ?: 0
            ActionRow(null, stringResource(R.string.settings_group_sync_max_wait_title),
                if (maxWait == 0) stringResource(R.string.settings_group_sync_max_wait_none)
                else pluralStringResource(R.plurals.settings_group_sync_max_wait_minutes, maxWait, maxWait),
                // a bunch of one never waits
                enabled = (prefs.string(key(R.string.pref_key_group_sync), "0").toLongOrNull() ?: 0) > 1) { dialog = DIALOG_GROUP_SYNC_MAX_WAIT }
            ActionRow(R.drawable.ic_power_plug_grey_24dp, stringResource(R.string.settings_battery_title),
                stringResource(if (unrestricted) R.string.settings_battery_unrestricted else R.string.settings_battery_restricted),
                onClick = host::changeBatteryOptimization)

            Category(R.string.settings_map_category)
            val details = MarkerDetail.parse(prefs.string(key(R.string.pref_key_marker_details), MarkerDetail.DEFAULT))
            ActionRow(R.drawable.ic_info_outline_grey600_24dp, stringResource(R.string.settings_marker_details_title),
                if (details.isEmpty()) stringResource(R.string.settings_marker_details_none)
                else details.map { stringResource(it.label) }.joinToString(", ")) { dialog = DIALOG_MARKER_DETAILS }
            ActionRow(R.drawable.ic_folder_grey600_24dp, stringResource(R.string.settings_osmdroid_label), onClick = host::importMapFile)
            ActionRow(R.drawable.ic_delete_grey_24dp, stringResource(R.string.settings_osmdroid_delete_label), onClick = host::deleteMapFile)

            val limitMb = prefs.string(key(R.string.pref_key_map_images), MapImages.DEFAULT_LIMIT_MB.toString()).toIntOrNull() ?: MapImages.DEFAULT_LIMIT_MB
            ActionRow(R.drawable.ic_map_grey_24dp, stringResource(R.string.settings_map_images_title),
                (if (limitMb == 0) stringResource(R.string.settings_map_images_no_limit)
                else stringResource(R.string.settings_map_images_limit, fileSize(context, MapImages.bytes(limitMb)))) +
                    "\n" + stringResource(R.string.settings_map_images_used, fileSize(context, mapImages.sumOf { it.bytes }))) {
                dialog = DIALOG_MAP_IMAGES
            }
            if (mapImages.isNotEmpty()) {
                ActionRow(R.drawable.ic_delete_grey_24dp, stringResource(R.string.settings_map_images_clear),
                    stringResource(R.string.settings_map_images_clear_summary)) { dialog = DIALOG_CLEAR_MAP_IMAGES }
            }

            Category(R.string.settings_debug_category)
            ActionRow(R.drawable.ic_baseline_list_alt_24, stringResource(R.string.settings_syslog_label), onClick = host::openActivityLog)
        }
    }

    val close = { dialog = null }
    when (dialog) {
        DIALOG_PROVIDERS -> ChoiceDialog(
            stringResource(R.string.settings_providers_title),
            PROVIDERS.map { it.first to stringResource(it.second) },
            prefs.string(key(R.string.pref_key_providers), "1"),
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_providers), it)
            host.providersChanged(it)
        }
        DIALOG_KEYWORD -> TextDialog(
            stringResource(R.string.settings_sms_keyword_title),
            listOf(
                stringResource(R.string.settings_sms_keyword_long),
                stringResource(R.string.settings_sms_keyword_long2),
                stringResource(R.string.settings_sms_keyword_long3, "alarm", "startlogjobs", "stoplogjobs", "createlogjob"),
            ).joinToString("\n"),
            prefs.string(key(R.string.pref_key_sms_keyword), "phonetrack"),
            error = stringResource(R.string.error_invalid_sms_keyword),
            isValid = ::isValidSmsKeyword,
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_sms_keyword), it)
        }
        DIALOG_SMS_HELP -> SmsHelpDialog(onDismiss = close)
        DIALOG_SMS_ALLOWED -> AllowedNumbersDialog(onDismiss = close)
        DIALOG_SMS_SENDERS -> ChoiceDialog(
            stringResource(R.string.settings_sms_senders_title),
            SMS_SENDER_MODES.map { it.first.value to stringResource(it.second) },
            prefs.string(key(R.string.pref_key_sms_senders), SmsSenders.Mode.CONTACTS.value),
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_sms_senders), it)
            if (it == SmsSenders.Mode.CONTACTS.value && !canReadContacts) host.requestSmsPermissions()
        }
        DIALOG_MARKER_DETAILS -> MarkerDetailsDialog(
            MarkerDetail.parse(prefs.string(key(R.string.pref_key_marker_details), MarkerDetail.DEFAULT)),
            onDismiss = close,
        ) { prefs.set(key(R.string.pref_key_marker_details), MarkerDetail.write(it)) }
        DIALOG_MAP_IMAGES -> ChoiceDialog(
            stringResource(R.string.settings_map_images_title),
            MapImages.LIMITS_MB.map {
                it.toString() to if (it == 0) stringResource(R.string.settings_map_images_no_limit) else fileSize(context, MapImages.bytes(it))
            },
            prefs.string(key(R.string.pref_key_map_images), MapImages.DEFAULT_LIMIT_MB.toString()),
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_map_images), it)
            changeMapImages { MapImages.trim(context, MapImages.bytes(it.toInt())) }
        }
        DIALOG_CLEAR_MAP_IMAGES -> ClearMapImagesDialog(mapImages, clearing, onDismiss = close) { stored ->
            changeMapImages(stored.source) { MapImages.clear(context, stored.source) }
        }
        DIALOG_STORED_POSITIONS -> TextDialog(
            stringResource(R.string.settings_stored_positions_title),
            stringResource(R.string.settings_stored_positions_message),
            prefs.string(key(R.string.pref_key_stored_positions), StoredPositions.DEFAULT_LIMIT.toString()),
            error = stringResource(R.string.settings_stored_positions_error, StoredPositions.MAX_LIMIT),
            isValid = { it.isNotEmpty() && StoredPositions.parse(it) != null },
            number = true,
            hint = { text ->
                StoredPositions.parse(text)?.let {
                    resources.getString(R.string.settings_stored_positions_size, fileSize(context, StoredPositions.bytes(it)))
                }
            },
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_stored_positions), it.toInt().toString())
            limitChanged++
        }
        DIALOG_JUMP_MAX_SPEED -> TextDialog(
            stringResource(R.string.settings_jump_max_speed_title),
            stringResource(R.string.settings_jump_max_speed_long, JumpLimits.DEFAULT_MAX_KMH),
            prefs.string(key(R.string.pref_key_jump_max_speed), JumpLimits.DEFAULT_MAX_KMH.toString()),
            error = stringResource(R.string.settings_jump_range_error, JumpLimits.KMH_RANGE.first, JumpLimits.KMH_RANGE.last),
            isValid = { JumpLimits.parse(it, JumpLimits.KMH_RANGE) != null },
            number = true,
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_jump_max_speed), it.toInt().toString())
        }
        DIALOG_JUMP_MAX_ACCELERATION -> TextDialog(
            stringResource(R.string.settings_jump_max_acceleration_title),
            stringResource(R.string.settings_jump_max_acceleration_long, JumpLimits.DEFAULT_MAX_ACCELERATION),
            prefs.string(key(R.string.pref_key_jump_max_acceleration), JumpLimits.DEFAULT_MAX_ACCELERATION.toString()),
            error = stringResource(R.string.settings_jump_range_error, JumpLimits.ACCELERATION_RANGE.first, JumpLimits.ACCELERATION_RANGE.last),
            isValid = { JumpLimits.parse(it, JumpLimits.ACCELERATION_RANGE) != null },
            number = true,
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_jump_max_acceleration), it.toInt().toString())
        }
        DIALOG_GROUP_SYNC -> TextDialog(
            stringResource(R.string.settings_group_sync_title),
            stringResource(R.string.settings_group_sync_long),
            prefs.string(key(R.string.pref_key_group_sync), "0"),
            error = stringResource(R.string.error_invalid_group_sync),
            isValid = ::isValidGroupSync,
            number = true,
            onDismiss = close,
        ) {
            close()
            // stored as text, as before; leading zeros dropped
            prefs.set(key(R.string.pref_key_group_sync), it.toLong().toString())
            host.uploadRulesChanged()
        }
        DIALOG_GROUP_SYNC_MAX_WAIT -> TextDialog(
            stringResource(R.string.settings_group_sync_max_wait_title),
            stringResource(R.string.settings_group_sync_max_wait_long),
            prefs.string(key(R.string.pref_key_group_sync_max_wait), UploadWorker.DEFAULT_MAX_WAIT_MINUTES.toString()),
            error = stringResource(R.string.error_invalid_group_sync),
            isValid = ::isValidGroupSync,
            number = true,
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_group_sync_max_wait), it.toLong().toString())
            host.uploadRulesChanged()
        }
        DIALOG_COLOR -> ColorPicker(
            prefs.int(key(R.string.pref_key_color), defaultColor),
            onDismiss = close,
        ) {
            close()
            prefs.set(key(R.string.pref_key_color), it)
            host.colorChanged()
        }
    }
}

private const val DIALOG_PROVIDERS = "providers"
private const val DIALOG_KEYWORD = "keyword"
private const val DIALOG_GROUP_SYNC = "groupSync"
private const val DIALOG_GROUP_SYNC_MAX_WAIT = "groupSyncMaxWait"
private const val DIALOG_COLOR = "color"
private const val DIALOG_JUMP_MAX_SPEED = "jumpMaxSpeed"
private const val DIALOG_JUMP_MAX_ACCELERATION = "jumpMaxAcceleration"
private const val DIALOG_MARKER_DETAILS = "markerDetails"
private const val DIALOG_MAP_IMAGES = "mapImages"
private const val DIALOG_CLEAR_MAP_IMAGES = "clearMapImages"
private const val DIALOG_STORED_POSITIONS = "storedPositions"
private const val DIALOG_SMS_HELP = "smsHelp"
private const val DIALOG_SMS_SENDERS = "smsSenders"
private const val DIALOG_SMS_ALLOWED = "smsAllowed"

@Composable
internal fun Category(title: Int) {
    HorizontalDivider()
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun RowContent(icon: Int?, title: String, summary: String?, trailing: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(32.dp))
        } else {
            Spacer(Modifier.width(56.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!summary.isNullOrEmpty()) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(16.dp))
        trailing()
    }
}

/** A row that opens something: another screen, a dialog or a file picker. */
@Composable
internal fun ActionRow(
    icon: Int?, title: String, summary: String? = null, trailing: @Composable () -> Unit = {}, enabled: Boolean = true, onClick: () -> Unit,
) {
    // greyed out as Material does for disabled content
    Box(Modifier.clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.38f)) { RowContent(icon, title, summary, trailing) }
}

/** An on/off row; the whole row toggles, and a long press does [onLongClick] if given. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToggleRow(
    icon: Int, title: String, summary: String, checked: Boolean, onLongClick: (() -> Unit)? = null, onChange: (Boolean) -> Unit,
) {
    val modifier = if (onLongClick == null) {
        Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
    } else {
        Modifier
            .combinedClickable(role = Role.Switch, onLongClick = onLongClick) { onChange(!checked) }
            .semantics { toggleableState = ToggleableState(checked) }
    }
    Box(modifier) {
        RowContent(icon, title, summary) { Switch(checked = checked, onCheckedChange = null) }
    }
}

/** An on/off row stored under [key]; [changed] runs after the new value is saved. */
@Composable
private fun SwitchRow(
    prefs: SettingsPrefs, key: String, icon: Int, title: Int, summary: Int,
    default: Boolean = false, changed: (Boolean) -> Unit = {},
) {
    ToggleRow(icon, stringResource(title), stringResource(summary), prefs.bool(key, default)) {
        prefs.set(key, it)
        changed(it)
    }
}

@Composable
private fun ChoiceDialog(
    title: String, choices: List<Pair<String, String>>, current: String,
    onDismiss: () -> Unit, onChoose: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((value, name) in choices) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = value == current, role = Role.RadioButton) { onChoose(value) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == current, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

/** A checkbox for each detail a marker's bubble can show; a change is saved right away. */
@Composable
private fun MarkerDetailsDialog(shown: List<MarkerDetail>, onDismiss: () -> Unit, onChange: (List<MarkerDetail>) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_marker_details_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_marker_details_message), Modifier.padding(bottom = 8.dp))
                for (detail in MarkerDetail.entries) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = detail in shown, role = Role.Checkbox) { on ->
                                onChange(MarkerDetail.entries.filter { if (it == detail) on else it in shown })
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = detail in shown, onCheckedChange = null)
                        Spacer(Modifier.width(16.dp))
                        Text(stringResource(detail.label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_ok)) } },
    )
}

/** The stored images of each map layer, each with a button to remove them. */
@Composable
internal fun ClearMapImagesDialog(
    stored: List<MapImages.Stored>, clearing: Set<String>, onDismiss: () -> Unit, onClear: (MapImages.Stored) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_map_images_clear)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (stored.isEmpty()) {
                    Text(stringResource(R.string.settings_map_images_none))
                } else {
                    Text(stringResource(R.string.settings_map_images_clear_warning), Modifier.padding(bottom = 8.dp))
                }
                for (layer in stored) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(layer.layer, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (layer.source in clearing) stringResource(R.string.settings_map_images_clearing)
                                else fileSize(LocalContext.current, layer.bytes),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (layer.source in clearing) {
                            // as tall as the button, so nothing moves
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp).testTag("clearing-${layer.source}"))
                            }
                        } else {
                            TextButton(onClick = { onClear(layer) }, modifier = Modifier.testTag("clear-${layer.source}")) {
                                Text(stringResource(R.string.settings_map_images_clear_one))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_ok)) } },
    )
}

private fun fileSize(context: Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes)

/**
 * Asks for a value; OK stays off while [isValid] says no, with [error] under the field. Otherwise
 * [hint] goes there, if it gives one for the value.
 */
@Composable
private fun TextDialog(
    title: String, message: String, current: String, error: String, isValid: (String) -> Boolean,
    number: Boolean = false, hint: (String) -> String? = { null }, onDismiss: () -> Unit, onSave: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(current) }
    val trimmed = text.trim()
    val valid = isValid(trimmed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = !valid,
                    supportingText = (if (valid) hint(trimmed) else error)?.let { { Text(it) } },
                    keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(trimmed) }, enabled = valid) { Text(stringResource(R.string.simple_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}
