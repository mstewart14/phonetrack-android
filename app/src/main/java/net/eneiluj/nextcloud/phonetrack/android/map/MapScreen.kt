package net.eneiluj.nextcloud.phonetrack.android.map

import android.widget.Toast
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.OverflowMenu
import java.text.SimpleDateFormat
import java.util.Locale

/** What the map screen asks of its activity. */
interface MapHost {
    fun importMapFile()
    fun deleteMapFile()
    /** Null when the launcher can't pin shortcuts. */
    val pinToHomeScreen: (() -> Unit)?
}

private enum class Setting { FREQUENCY, LAST_MINUTES }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(model: MapViewModel, host: MapHost, map: TrackMap) {
    val state = model.state
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<Setting?>(null) }
    var choosingLayer by rememberSaveable { mutableStateOf(false) }
    var coloring by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            model.messageShown()
        }
    }
    var editingKey by rememberSaveable { mutableStateOf(false) }
    val closeThen: (() -> Unit) -> Unit = { action -> scope.launch { drawer.close() }; action() }

    ModalNavigationDrawer(
        drawerState = drawer,
        // dragging must move the map, not open the drawer
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DrawerHeader(state.title)
                    Devices(
                        state,
                        onSelect = { device -> closeThen { model.select(device) } },
                        onToggle = model::toggleDevice,
                        onToggleAll = model::toggleAllDevices,
                        onChooseColor = { device -> coloring = device },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    if (state.canShowSession) {
                        SwitchItem(R.string.map_whole_session, R.drawable.ic_group_work_grey_24dp, state.wholeSession, "whole-session", onChange = model::setWholeSession)
                    }
                    // a job map shows only the phone's points: on, and greyed out until it shows the whole session
                    val jobOnly = state.jobMap && !state.wholeSession
                    SwitchItem(
                        R.string.map_phone_only, R.drawable.ic_phone_android_grey_24dp, jobOnly || state.phoneOnly, "phone-only",
                        enabled = !jobOnly, onChange = model::setPhoneOnly,
                    )
                    // the phone's points come in as they're logged: nothing to refresh
                    if (!state.phoneView) {
                        SettingItem(R.string.action_frequency, R.drawable.ic_timer_grey_24dp, stringResource(R.string.map_seconds, state.frequency)) {
                            editing = Setting.FREQUENCY
                        }
                    }
                    val lastMinutes = timeFilterLabel(state.lastMinutes)
                    SettingItem(R.string.action_map_last_min, R.drawable.ic_baseline_av_timer_24, lastMinutes) { editing = Setting.LAST_MINUTES }
                    host.pinToHomeScreen?.let { pin ->
                        SettingItem(R.string.action_pin_to_homescreen, R.drawable.ic_add_menu_grey_24dp, null) { closeThen(pin) }
                    }
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            val title = if (state.jobMap && !state.wholeSession) R.string.map_job_title else R.string.simple_map_title
                            Text(stringResource(title, state.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (state.phoneView) {
                                Text(
                                    stringResource(R.string.map_phone_only_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(painterResource(R.drawable.ic_baseline_menu_24), contentDescription = stringResource(R.string.action_open_menu))
                        }
                    },
                    actions = {
                        OverflowMenu { close ->
                            DropdownMenuItem(text = { Text(stringResource(R.string.settings_osmdroid_label)) }, onClick = { close(); host.importMapFile() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.settings_osmdroid_delete_label)) }, onClick = { close(); host.deleteMapFile() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.map_thunderforest_key)) }, onClick = { close(); editingKey = true })
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                AndroidView(
                    factory = { map.view },
                    modifier = Modifier.fillMaxSize().testTag("map"),
                    update = {
                        map.apply(state.options)
                        map.show(state.devices, state.selected)
                    },
                )
                HistoryNote(state, Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 40.dp, end = 72.dp))
                MapButtons(
                    state.options,
                    onLayers = { choosingLayer = true },
                    onZoom = model::zoomToDevices,
                    onChange = model::changeOptions,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                )
            }
        }
    }

    LaunchedEffect(state.zoomRequest) {
        if (state.zoomRequest > 0) map.zoomTo(state.devices, state.selected)
    }

    if (editing == Setting.LAST_MINUTES) {
        TimeFilterDialog(state.lastMinutes, onDismiss = { editing = null }) { minutes ->
            editing = null
            model.setLastMinutes(minutes)
        }
    }

    if (editing == Setting.FREQUENCY) {
        NumberDialog(
            title = stringResource(R.string.map_choose_frequency_dialog_title),
            message = stringResource(R.string.map_choose_frequency_dialog_message),
            value = state.frequency,
            onDismiss = { editing = null },
        ) { seconds ->
            editing = null
            model.setFrequency(seconds)
        }
    }

    state.askMore?.let { MoreHistoryDialog(it, model::loadMore) }

    coloring?.let { name ->
        val device = state.devices.find { it.name == name }
        if (device == null) {
            coloring = null
        } else {
            ColorDialog(device, onDismiss = { coloring = null }) { color ->
                coloring = null
                model.chooseColor(name, color)
            }
        }
    }

    if (editingKey) {
        KeyDialog(model.thunderforestKey(), onDismiss = { editingKey = false }) { key ->
            editingKey = false
            model.setThunderforestKey(key)
            map.reloadLayer()
        }
    }

    if (choosingLayer) {
        val context = LocalContext.current
        val layers = remember { MapLayers.names(context) }
        LayerDialog(layers, state.options.layer, onDismiss = { choosingLayer = false }) { layer ->
            choosingLayer = false
            model.changeOptions { it.copy(layer = layer) }
        }
    }
}

/** What of the history is on the map, while it isn't all there. */
@Composable
internal fun HistoryNote(state: MapState, modifier: Modifier) {
    // each note once for each time filter
    var loadingDismissed by rememberSaveable(state.lastMinutes) { mutableStateOf(false) }
    var incompleteDismissed by rememberSaveable(state.lastMinutes) { mutableStateOf(false) }
    val loading = state.loading
    val text = when {
        loading && !loadingDismissed -> state.loadedBackTo?.let {
            stringResource(R.string.map_history_loading_back_to, noteTime(it))
        } ?: stringResource(R.string.map_history_loading)
        !loading && state.incomplete && !incompleteDismissed -> {
            val lines = state.devices.map { it.line }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return
            val count = state.devices.sumOf { it.count }
            pluralStringResource(R.plurals.map_history_newest, count, count) + "\n" + stringResource(
                R.string.map_history_range,
                noteTime(lines.minOf { it.first().timestamp }),
                noteTime(lines.maxOf { it.last().timestamp }),
            )
        }
        else -> return
    }
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f, fill = false).padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { if (loading) loadingDismissed = true else incompleteDismissed = true }) {
                Icon(painterResource(R.drawable.ic_close_24), contentDescription = stringResource(R.string.map_history_dismiss))
            }
        }
    }
}

private fun noteTime(timestamp: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(timestamp * 1000)

@Composable
private fun MoreHistoryDialog(points: Int, onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(R.string.map_history_ask_title)) },
        text = { Text(stringResource(R.string.map_history_ask_message, points)) },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.map_history_ask_yes)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.map_history_ask_no)) } },
    )
}

@Composable
private fun DrawerHeader(session: String) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val logo = remember(context) { ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap()?.asImageBitmap() }
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(primary, primary.copy(alpha = 0.7f))))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        logo?.let { Image(it, contentDescription = null, Modifier.size(48.dp)) }
        Spacer(Modifier.width(12.dp))
        Text(session, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun Devices(
    state: MapState,
    onSelect: (String?) -> Unit,
    onToggle: (String) -> Unit,
    onToggleAll: () -> Unit,
    onChooseColor: (String) -> Unit,
) {
    Spacer(Modifier.size(8.dp))
    DeviceRow(
        name = stringResource(R.string.item_all_devices_label),
        detail = null,
        color = null,
        selected = state.selected == null,
        shown = state.devices.any { it.shown },
        toggleLabel = stringResource(R.string.action_show_all_tracks),
        tag = "all",
        onClick = { onSelect(null) },
        onToggle = onToggleAll,
    )
    for (device in state.devices) {
        val count = device.count
        DeviceRow(
            name = device.name,
            detail = lastSeen(device.last.timestamp) + " · " + pluralStringResource(R.plurals.map_points, count, count),
            color = colorOf(device.color),
            selected = state.selected == device.name,
            shown = device.shown,
            toggleLabel = stringResource(R.string.action_show_track, device.name),
            tag = device.name,
            // no points inside the time filter: nothing to show
            toggleEnabled = count > 0,
            onClick = { onSelect(device.name) },
            onToggle = { onToggle(device.name) },
            onChooseColor = { onChooseColor(device.name) },
        )
    }
}

/** A device in the drawer: tap to go to it; the line at the end shows or hides it on the map. */
@Composable
private fun DeviceRow(
    name: String,
    detail: String?,
    color: Color?,
    selected: Boolean,
    shown: Boolean,
    toggleLabel: String,
    tag: String,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    toggleEnabled: Boolean = true,
    /** Null for "All devices", which has no colour. */
    onChooseColor: (() -> Unit)? = null,
) {
    NavigationDrawerItem(
        label = {
            Column {
                Text(name)
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        selected = selected,
        onClick = onClick,
        icon = {
            if (onChooseColor == null) {
                Icon(
                    painterResource(R.drawable.ic_check_box_grey_24dp),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                IconButton(onClick = onChooseColor, modifier = Modifier.testTag("color-$tag")) {
                    Icon(
                        painterResource(R.drawable.ic_phone_android_grey_24dp),
                        contentDescription = stringResource(R.string.action_choose_color, name),
                        tint = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        badge = {
            IconToggleButton(
                checked = shown,
                onCheckedChange = { onToggle() },
                enabled = toggleEnabled,
                modifier = Modifier.testTag("show-$tag"),
            ) {
                Icon(
                    painterResource(R.drawable.ic_timeline_24),
                    contentDescription = toggleLabel,
                    tint = when {
                        shown -> color ?: MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                )
            }
        },
        modifier = Modifier.padding(horizontal = 12.dp).testTag("device-$tag"),
    )
}

private fun colorOf(color: String?): Color? =
    color?.let { c -> runCatching { Color((if (c.startsWith("#")) c else "#$c").toColorInt()) }.getOrNull() }

/** Today's points show the time only, older ones the date too. */
private fun lastSeen(timestamp: Long): String {
    val millis = timestamp * 1000
    val pattern = if (DateUtils.isToday(millis)) "HH:mm:ss" else "yyyy-MM-dd HH:mm:ss"
    return SimpleDateFormat(pattern, Locale.ROOT).format(millis)
}

@Composable
private fun SettingItem(label: Int, icon: Int, value: String?, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(stringResource(label)) },
        selected = false,
        onClick = onClick,
        icon = { Icon(painterResource(icon), contentDescription = null) },
        badge = value?.let { { Text(it) } },
        modifier = Modifier.padding(horizontal = 12.dp),
    )
}

/** A drawer row that turns something on or off; the whole row toggles it. */
@Composable
private fun SwitchItem(label: Int, icon: Int, checked: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // greyed out as Material does for disabled content
    val color = MaterialTheme.colorScheme.onSurfaceVariant.let { if (enabled) it else it.copy(alpha = 0.38f) }
    Row(
        Modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(start = 16.dp, end = 24.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = color)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = color)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** The buttons over the map, top right; those that stay on are filled. A long press shows each one's name. */
@Composable
private fun MapButtons(
    options: MapOptions,
    onLayers: () -> Unit,
    onZoom: () -> Unit,
    onChange: ((MapOptions) -> MapOptions) -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(R.drawable.ic_layers_24, R.string.map_choose_layer, onLayers)
        Toggle(R.drawable.ic_crosshairs_gps_grey_24dp, R.string.center_map, options.myPosition) { onChange(MapOptions::toggleMyPosition) }
        Toggle(R.drawable.ic_directions_grey_24dp, R.string.follow_me, options.followMe) { onChange(MapOptions::toggleFollowMe) }
        Action(R.drawable.ic_magnify_grey_24dp, R.string.zoom_all_markers, onZoom)
        Toggle(R.drawable.ic_magnify_plus_outline_grey_24dp, R.string.auto_zoom, options.autoZoom) { onChange(MapOptions::toggleAutoZoom) }
        Toggle(R.drawable.ic_rotate_left_black_24dp, R.string.allow_rotation, options.rotation) { onChange(MapOptions::toggleRotation) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Named(label: String, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Start),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        content = content,
    )
}

@Composable
private fun Action(icon: Int, label: Int, onClick: () -> Unit) {
    val name = stringResource(label)
    Named(name) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Icon(painterResource(icon), contentDescription = name)
        }
    }
}

@Composable
private fun Toggle(icon: Int, label: Int, checked: Boolean, onToggle: () -> Unit) {
    val name = stringResource(label)
    Named(name) {
        FilledIconToggleButton(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Icon(painterResource(icon), contentDescription = name)
        }
    }
}

@Composable
private fun NumberDialog(
    title: String,
    message: String,
    value: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val text = value.toString()
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    val number = field.text.toIntOrNull()?.takeIf { it > 0 }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message)
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = number == null,
                    modifier = Modifier.focusRequester(focus).testTag("number"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { number?.let(onConfirm) }, enabled = number != null) { Text(stringResource(R.string.simple_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The time filter in its largest whole unit: "90 min", "2 h", "7 days", or "All". */
@Composable
private fun timeFilterLabel(minutes: Int): String {
    val (amount, unit) = TimeUnitChoice.largestFor(minutes)
    return when {
        minutes <= 0 -> stringResource(R.string.map_all_time)
        unit == TimeUnitChoice.DAYS -> pluralStringResource(R.plurals.map_days, amount, amount)
        unit == TimeUnitChoice.HOURS -> stringResource(R.string.map_hours, amount)
        else -> stringResource(R.string.map_minutes, amount)
    }
}

/** The time filter is saved in minutes; it's entered in minutes, hours or days. */
internal enum class TimeUnitChoice(val minutes: Int, val label: Int) {
    MINUTES(1, R.string.map_unit_minutes),
    HOURS(60, R.string.map_unit_hours),
    DAYS(24 * 60, R.string.map_unit_days),
    ;

    companion object {
        /** [minutes] as a whole number of the largest unit that fits exactly. */
        fun largestFor(minutes: Int): Pair<Int, TimeUnitChoice> {
            val unit = entries.reversed().firstOrNull { minutes > 0 && minutes % it.minutes == 0 } ?: MINUTES
            return minutes / unit.minutes to unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeFilterDialog(minutes: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val (startAmount, startUnit) = TimeUnitChoice.largestFor(minutes)
    var unit by remember { mutableStateOf(startUnit) }
    val text = startAmount.toString()
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    // at most a little over 4000 years, which still fits in minutes
    val amount = field.text.toIntOrNull()?.takeIf { it >= 0 && it <= Int.MAX_VALUE / unit.minutes }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_time_filter_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.map_time_filter_message))
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = amount == null,
                    supportingText = { Text(stringResource(R.string.map_time_filter_all)) },
                    modifier = Modifier.focusRequester(focus).testTag("number"),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    TimeUnitChoice.entries.forEachIndexed { index, choice ->
                        SegmentedButton(
                            selected = unit == choice,
                            onClick = { unit = choice },
                            shape = SegmentedButtonDefaults.itemShape(index, TimeUnitChoice.entries.size),
                            label = { Text(stringResource(choice.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { amount?.let { onConfirm(it * unit.minutes) } }, enabled = amount != null) {
                Text(stringResource(R.string.simple_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The palette as swatches, plus dropping a colour kept only on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorDialog(device: DeviceView, onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_color_title, device.name)) },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (hex in MapData.PALETTE) {
                    val current = hex.equals(device.color, ignoreCase = true)
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(hex.toColorInt()))
                            .border(if (current) 4.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .selectable(selected = current, role = Role.RadioButton) { onChoose(hex) }
                            .testTag("swatch-$hex"),
                    )
                }
            }
        },
        confirmButton = {
            if (device.colorChosen) TextButton(onClick = { onChoose(null) }) { Text(stringResource(R.string.map_color_automatic)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

/** Thunderforest's API key, for OpenCycleMap; [onSave] gets null to remove it. */
@Composable
private fun KeyDialog(current: String?, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_thunderforest_key)) },
        text = {
            Column {
                Text(stringResource(R.string.map_thunderforest_key_message))
                Spacer(Modifier.size(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.trim() },
                    singleLine = true,
                    label = { Text(stringResource(R.string.map_thunderforest_key_label)) },
                    modifier = Modifier.fillMaxWidth().testTag("thunderforest-key"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotEmpty()) { Text(stringResource(R.string.simple_ok)) }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.map_thunderforest_key_remove)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) }
            }
        },
    )
}

@Composable
private fun LayerDialog(layers: List<String>, current: String, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_choose_layer)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (layer in layers) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = layer == current, role = Role.RadioButton) { onChoose(layer) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = layer == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(layer)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}
