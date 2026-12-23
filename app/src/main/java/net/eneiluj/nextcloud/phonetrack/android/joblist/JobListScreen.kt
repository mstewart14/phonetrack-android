package net.eneiluj.nextcloud.phonetrack.android.joblist

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.service.BatterySaver
import net.eneiluj.nextcloud.phonetrack.util.GpxRange

/** What the job list asks of its activity. */
interface JobListHost {
    fun openJob(id: Long, kind: JobKind)
    fun newJob(kind: JobKind)
    fun newSession(name: String)
    fun openMap(sessionId: Long)
    /** A map of one job's positions stored on this phone. */
    fun openJobMap(jobId: Long)
    fun openAccount()
    fun openSettings()
    fun openAbout()
    /** Pull to refresh: syncs sessions and sends what's pending. */
    fun refresh()
    val hasAccount: Boolean
    val lastMapSession: Long
}

/**
 * The main screen: the log jobs, with a drawer to filter them and reach the map, settings
 * and About. Swipe a job right to switch it on or off, left to delete it; long-press to
 * select several.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobListScreen(
    model: JobListViewModel,
    host: JobListHost,
    snackbar: SnackbarHostState,
    refreshing: Boolean,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val list = rememberLazyListState()
    val searching = model.query != null
    var newSheet by rememberSaveable { mutableStateOf(false) }
    var newSession by rememberSaveable { mutableStateOf(false) }
    var mapChoice by remember { mutableStateOf<List<DBSession>?>(null) }
    // GPX export: the job asked about (range dialog open), then the job and range being saved
    // while the file picker is open
    var gpxAsk by rememberSaveable { mutableStateOf<Long?>(null) }
    var gpxJob by rememberSaveable { mutableStateOf<Long?>(null) }
    var gpxRange by rememberSaveable { mutableStateOf(GpxRange.ALL) }
    val gpxPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val id = gpxJob
        gpxJob = null
        if (id != null && uri != null) model.exportGpx(id, gpxRange, uri)
    }
    val selecting = model.selected.isNotEmpty()

    LaunchedEffect(model) {
        model.events.collect { event ->
            when (event) {
                is JobListEvent.Message -> snackbar.showSnackbar(event.text)
                is JobListEvent.Deleted -> {
                    val text = if (event.count == 1) resources.getString(R.string.action_logjob_deleted)
                    else resources.getQuantityString(R.plurals.logjobs_deleted, event.count, event.count)
                    // with an action, a snackbar stays until tapped unless given a duration
                    val result = snackbar.showSnackbar(text, resources.getString(R.string.action_undo), duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) event.undo()
                }
            }
        }
    }

    fun openMap() = scope.launch {
        val sessions = model.sessions()
        when (sessions.size) {
            0 -> snackbar.showSnackbar(resources.getString(R.string.map_choose_session_dialog_impossible))
            1 -> host.openMap(sessions[0].id)
            else -> mapChoice = sessions
        }
    }

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = selecting) { model.clearSelection() }
    BackHandler(enabled = searching && !selecting) { model.search(null) }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            Drawer(model, host, onFilter = { filter ->
                model.select(filter)
                scope.launch {
                    drawer.close()
                    list.scrollToItem(0)
                }
            }, onMenu = { action ->
                scope.launch { drawer.close() }
                when (action) {
                    MenuAction.MAP -> openMap()
                    MenuAction.SETTINGS -> host.openSettings()
                    MenuAction.ABOUT -> host.openAbout()
                    MenuAction.ACCOUNT -> host.openAccount()
                }
            })
        },
    ) {
        Scaffold(
            topBar = {
                when {
                    selecting -> SelectionBar(model.selected.size, onClose = model::clearSelection) {
                        model.requestDelete(model.selected)
                    }
                    searching -> SearchBar(model.query.orEmpty(), onQuery = model::search) { model.search(null) }
                    else -> MainBar(
                        subtitle = stringResource(model.filter.label),
                        account = model.account,
                        onMenu = { scope.launch { drawer.open() } },
                        onSearch = { model.search("") },
                        onAccount = host::openAccount,
                    )
                }
            },
            floatingActionButton = {
                if (!searching && !selecting) {
                    ExtendedFloatingActionButton(
                        onClick = { newSheet = true },
                        icon = { Icon(painterResource(R.drawable.ic_add_white_24dp), contentDescription = null) },
                        text = { Text(stringResource(R.string.fab_new)) },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = host::refresh,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                LazyColumn(Modifier.fillMaxSize().testTag("jobs"), state = list, contentPadding = PaddingValues(bottom = 88.dp)) {
                    model.httpPaused?.let { paused ->
                        item(key = "paused") {
                            HttpPausedBanner(paused) {
                                val id = paused.firstJobId
                                val job = model.rows?.firstOrNull { it.id == id }
                                if (id == null) host.openAccount() else host.openJob(id, job?.kind ?: JobKind.CUSTOM)
                            }
                        }
                    }
                    model.batterySaver?.let { effect ->
                        item(key = "battery-saver") { BatterySaverBanner(effect, onSettings = host::openSettings) }
                    }
                    items(model.rows.orEmpty(), key = { it.id }) { row ->
                        JobRowItem(
                            row = row,
                            query = model.query,
                            showSent = model.showSent,
                            selected = row.id in model.selected,
                            onClick = {
                                if (selecting) model.toggleSelected(row.id) else host.openJob(row.id, row.kind)
                            },
                            onLongClick = { model.toggleSelected(row.id) },
                            onToggle = { model.toggle(row.id) },
                            onDelete = { model.requestDelete(listOf(row.id)) },
                            onInfo = { model.showInfo(row.id) },
                            onMap = { host.openJobMap(row.id) },
                            onGpx = { gpxAsk = row.id },
                        )
                    }
                }
            }
        }
    }

    gpxAsk?.let { id ->
        GpxRangeDialog(onDismiss = { gpxAsk = null }) { range ->
            gpxAsk = null
            scope.launch {
                val name = model.gpxFileName(id, range) ?: return@launch
                gpxJob = id
                gpxRange = range
                gpxPicker.launch(name)
            }
        }
    }

    if (newSheet) {
        NewItemSheet(hasAccount = host.hasAccount, onDismiss = { newSheet = false }) { kind ->
            newSheet = false
            if (kind == null) newSession = true else host.newJob(kind)
        }
    }
    if (newSession) {
        CreateSessionDialog(onDismiss = { newSession = false }) { name ->
            newSession = false
            host.newSession(name)
        }
    }
    mapChoice?.let { sessions ->
        ChooseSessionDialog(sessions, host.lastMapSession, onDismiss = { mapChoice = null }) {
            mapChoice = null
            host.openMap(it)
        }
    }
    model.info?.let { info ->
        InfoDialog(info, onDismiss = model::closeInfo, onReset = { model.resetRun(info.id) })
    }
    model.pendingDelete?.let { pending ->
        ForgetTrustDialog(pending.forgettable, pending.ids.size, onAnswer = model::answerDelete)
    }
    if (model.askAutostart) AutostartDialog(onAnswer = model::answerAutostart)
}

@Composable
private fun AutostartDialog(onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(R.string.autostart_ask_title)) },
        text = { Text(stringResource(R.string.autostart_ask_message)) },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.simple_yes)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.simple_no)) } },
    )
}

private enum class MenuAction { MAP, SETTINGS, ABOUT, ACCOUNT }

@Composable
private fun Drawer(model: JobListViewModel, host: JobListHost, onFilter: (JobFilter) -> Unit, onMenu: (MenuAction) -> Unit) {
    ModalDrawerSheet {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            DrawerHeader(model.account) { onMenu(MenuAction.ACCOUNT) }
            Spacer(Modifier.height(8.dp))
            JobFilter.entries.forEach { filter ->
                NavigationDrawerItem(
                    label = { Text(stringResource(filter.label)) },
                    selected = model.filter == filter,
                    onClick = { onFilter(filter) },
                    icon = { Icon(painterResource(filter.icon), contentDescription = null) },
                    badge = { Text(model.counts.of(filter).toString()) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            listOf(
                Triple(MenuAction.MAP, R.string.simple_map, R.drawable.ic_map_grey_24dp),
                Triple(MenuAction.SETTINGS, R.string.action_settings, R.drawable.ic_settings_grey600_24dp),
                Triple(MenuAction.ABOUT, R.string.simple_about, R.drawable.ic_info_outline_grey600_24dp),
            ).forEach { (action, label, icon) ->
                NavigationDrawerItem(
                    label = { Text(stringResource(label)) },
                    selected = false,
                    onClick = { onMenu(action) },
                    icon = { Icon(painterResource(icon), contentDescription = null) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun DrawerHeader(account: AccountInfo, onAccount: () -> Unit) {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val logo = remember(context) {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap()?.asImageBitmap()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(primary, primary.copy(alpha = 0.7f))))
            .clickable(onClick = onAccount)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            logo?.let { Image(it, contentDescription = null, Modifier.size(48.dp)) }
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(account, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(12.dp))
            Text(
                account.label ?: stringResource(R.string.drawer_connect_hint),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun Avatar(account: AccountInfo, modifier: Modifier, tint: Color) {
    val avatar = account.avatar
    when {
        avatar != null -> Image(avatar, contentDescription = null, modifier.clip(CircleShape), contentScale = ContentScale.Crop)
        account.label != null -> Icon(painterResource(R.drawable.ic_nextcloud_logo_white), contentDescription = null, modifier, tint = tint)
        else -> Icon(painterResource(R.drawable.ic_account_circle_grey_24dp), contentDescription = null, modifier, tint = tint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainBar(subtitle: String, account: AccountInfo, onMenu: () -> Unit, onSearch: () -> Unit, onAccount: () -> Unit) {
    TopAppBar(
        title = {
            Column {
                Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onMenu) {
                Icon(painterResource(R.drawable.ic_baseline_menu_24), contentDescription = stringResource(R.string.action_open_menu))
            }
        },
        actions = {
            IconButton(onClick = onSearch) {
                Icon(painterResource(R.drawable.ic_search_white_24dp), contentDescription = stringResource(R.string.action_search))
            }
            IconButton(onClick = onAccount) {
                Avatar(account, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        title = {
            TextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text(stringResource(R.string.action_search)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag("search"),
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_arrow_back_grey600_24dp), contentDescription = stringResource(R.string.action_back))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(count: Int, onClose: () -> Unit, onDelete: () -> Unit) {
    TopAppBar(
        title = { Text(pluralStringResource(R.plurals.ab_selected, count, count)) },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_arrow_back_grey600_24dp), contentDescription = stringResource(R.string.simple_cancel))
            }
        },
        actions = {
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete_grey_24dp), contentDescription = stringResource(R.string.menu_delete))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
private fun HttpPausedBanner(paused: HttpPaused, onClick: () -> Unit) {
    val first = paused.firstLabel ?: stringResource(R.string.http_paused_account)
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Text(
            pluralStringResource(R.plurals.http_paused_banner, paused.count, first, paused.count),
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Explains gaps in a track; when it's the setting that stops logging, a tap opens the settings. */
@Composable
private fun BatterySaverBanner(effect: BatterySaver.Effect, onSettings: () -> Unit) {
    val text = when (effect) {
        BatterySaver.Effect.STOPPED -> R.string.battery_saver_stopped
        BatterySaver.Effect.NO_GPS_SCREEN_OFF -> R.string.battery_saver_no_gps
        BatterySaver.Effect.NO_LOCATION_SCREEN_OFF -> R.string.battery_saver_no_location
        BatterySaver.Effect.FEWER_SCREEN_OFF -> R.string.battery_saver_fewer
        BatterySaver.Effect.FOREGROUND_ONLY -> R.string.battery_saver_foreground
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (effect == BatterySaver.Effect.STOPPED) Modifier.clickable(onClick = onSettings) else Modifier),
    ) {
        Text(stringResource(text), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

private const val SWIPE_ACTION_GAP_MS = 700L

/** [text] with every case-insensitive occurrence of [query] coloured. */
fun highlight(text: String, query: String?, color: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    if (query.isNullOrBlank()) return@buildAnnotatedString
    var start = text.indexOf(query, ignoreCase = true)
    while (start >= 0) {
        addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), start, start + query.length)
        start = text.indexOf(query, start + query.length, ignoreCase = true)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JobRowItem(
    row: JobRow,
    query: String?,
    showSent: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onInfo: () -> Unit,
    onMap: () -> Unit,
    onGpx: () -> Unit,
) {
    // The row never stays swiped away: it snaps back at once, then the action runs. (An
    // animated return gets interrupted when toggling changes the row's height, the row
    // settles as swiped again, and the action repeats.) One action per swipe, whatever happens.
    val scope = rememberCoroutineScope()
    val toggle by rememberUpdatedState(onToggle)
    val delete by rememberUpdatedState(onDelete)
    val lastAction = remember { longArrayOf(Long.MIN_VALUE) }
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        backgroundContent = { SwipeBackground(state.dismissDirection) },
        modifier = Modifier.testTag("row-${row.id}"),
        onDismiss = { direction ->
            scope.launch { state.snapTo(SwipeToDismissBoxValue.Settled) }
            val now = SystemClock.uptimeMillis()
            if (lastAction[0] == Long.MIN_VALUE || now - lastAction[0] > SWIPE_ACTION_GAP_MS) {
                lastAction[0] = now
                if (direction == SwipeToDismissBoxValue.StartToEnd) toggle() else delete()
            }
        },
    ) {
        val highlightColor = colorResource(R.color.bg_attention)
        Surface(
            color = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        ) {
          Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        highlight(row.title, query, highlightColor),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.subtitle.isNotEmpty()) {
                        Text(
                            highlight(row.subtitle, query, highlightColor),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Switch(
                    checked = row.enabled,
                    onCheckedChange = { onToggle() },
                    modifier = Modifier.testTag("toggle-${row.id}"),
                )
                JobMenu(row, onInfo = onInfo, onMap = onMap, onGpx = onGpx, onDelete = onDelete)
            }
            StatusLine(row, showSent)
          }
        }
    }
    HorizontalDivider()
}

/** Under the row, at the end as before: positions sent (green), waiting (red), and whether located. */
@Composable
private fun StatusLine(row: JobRow, showSent: Boolean) {
    val sent = row.sent.takeIf { showSent && it > 0 }
    Row(
        // grows with the text size (a fixed height clipped the numbers at large text)
        Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp)
            .padding(end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
    ) {
        sent?.let { Count(it, pluralStringResource(R.plurals.status_sent, it, it), SentColor) }
        if (row.pending > 0) {
            Count(row.pending, pluralStringResource(R.plurals.status_pending, row.pending, row.pending), PendingColor)
        }
        if (row.enabled) {
            val (icon, label) = if (row.located) R.drawable.ic_location_found_grey_24dp to R.string.status_located
            else R.drawable.ic_location_searching_grey_24dp to R.string.status_searching
            Icon(painterResource(icon), contentDescription = stringResource(label), Modifier.size(16.dp), tint = LocationColor)
        }
    }
}

// the old list's colours
private val SentColor = Color(0xFF009900)
private val PendingColor = Color(0xFF990000)
private val LocationColor = Color(0xFF999999)

@Composable
private fun Count(count: Int, description: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(2.dp))
        Icon(painterResource(R.drawable.ic_notify_grey_24dp), contentDescription = description, Modifier.size(16.dp), tint = color)
    }
}

@Composable
private fun JobMenu(row: JobRow, onInfo: () -> Unit, onMap: () -> Unit, onGpx: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_baseline_more_vert_24), contentDescription = stringResource(R.string.action_more_options))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.display_info_menu_title)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_info_outline_grey600_24dp), contentDescription = null) },
                onClick = {
                    open = false
                    onInfo()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.job_map_menu_title)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_map_grey_24dp), contentDescription = null) },
                onClick = {
                    open = false
                    onMap()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.export_gpx_menu_title)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_save_grey_24dp), contentDescription = null) },
                onClick = {
                    open = false
                    onGpx()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_logjob_menu_title)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete_grey_24dp), contentDescription = null) },
                onClick = {
                    open = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue) {
    when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Box(
            Modifier
                .fillMaxSize()
                .background(colorResource(R.color.bg_warning))
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(stringResource(R.string.swipe_left), color = Color.White, style = MaterialTheme.typography.titleMedium)
        }
        SwipeToDismissBoxValue.EndToStart -> Box(
            Modifier
                .fillMaxSize()
                .background(colorResource(R.color.bg_attention))
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(painterResource(R.drawable.ic_delete_white_32dp), contentDescription = null, tint = Color.White)
        }
        SwipeToDismissBoxValue.Settled -> Unit
    }
}

/** The "New" sheet; [onPick] gets the kind of job, or null for a session. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewItemSheet(hasAccount: Boolean, onDismiss: () -> Unit, onPick: (JobKind?) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            @Composable
            fun option(icon: Int, title: Int, summary: Int, pick: JobKind?) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(pick) }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(20.dp))
                    Column {
                        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            option(R.drawable.ic_notify_24dp, R.string.fab_create_phonetrack, R.string.new_phonetrack_summary, JobKind.PHONETRACK)
            if (hasAccount) {
                option(R.drawable.ic_add_white_24dp, R.string.fab_create_session, R.string.new_session_summary, null)
                option(R.drawable.ic_location_on_white_24dp, R.string.fab_create_maps, R.string.new_maps_summary, JobKind.MAPS)
            }
            option(R.drawable.ic_link_white_24dp, R.string.fab_create_custom, R.string.new_custom_summary, JobKind.CUSTOM)
        }
    }
}

@Composable
private fun CreateSessionDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_title_create_session)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.dialog_msg_create_session))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.simple_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

@Composable
private fun GpxRangeDialog(onDismiss: () -> Unit, onChoose: (GpxRange) -> Unit) {
    val options = listOf(
        GpxRange.RUN to R.string.gpx_range_run,
        GpxRange.DAY to R.string.gpx_range_day,
        GpxRange.WEEK to R.string.gpx_range_week,
        GpxRange.ALL to R.string.gpx_range_all,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gpx_range_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (range, label) ->
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(range) }
                            .padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

@Composable
private fun ChooseSessionDialog(sessions: List<DBSession>, last: Long, onDismiss: () -> Unit, onChoose: (Long) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.map_choose_session_dialog_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                sessions.forEach { session ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.RadioButton) { onChoose(session.id) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = session.id == last, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(session.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

@Composable
private fun InfoDialog(info: JobInfo, onDismiss: () -> Unit, onReset: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_info_outline_grey600_24dp), contentDescription = null) },
        title = { Text(stringResource(R.string.logjob_info_dialog_title, info.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                info.lines.forEach { (icon, line) ->
                    Row {
                        Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(line, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_ok)) } },
        dismissButton = { TextButton(onClick = onReset) { Text(stringResource(R.string.reset_current_run)) } },
    )
}

/** Deleting left trust unused: delete and forget it, delete and keep it, or cancel (null). */
@Composable
private fun ForgetTrustDialog(forgettable: Forgettable, count: Int, onAnswer: (Boolean?) -> Unit) {
    var forget by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text(pluralStringResource(R.plurals.delete_logjobs_title, count, count)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.delete_unused_trust))
                forgettable.certificateHosts.forEach { Text("• " + stringResource(R.string.unused_certificate, it)) }
                forgettable.httpAddresses.forEach { Text("• " + stringResource(R.string.unused_http, it)) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Checkbox) { forget = !forget }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = forget, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.forget_unused_trust))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(forget) }) { Text(stringResource(R.string.menu_delete)) } },
        dismissButton = { TextButton(onClick = { onAnswer(null) }) { Text(stringResource(R.string.simple_cancel)) } },
    )
}

/** The SMS PhoneTrack sent when asked for its position, shown from its notification. */
@Composable
fun SmsInfoDialog(from: String, content: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_sms_grey_24dp), contentDescription = null) },
        title = { Text(stringResource(R.string.sms_notif_info_dialog_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.sms_notif_info_dialog_message1, from))
                Text(content, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.sms_notif_info_dialog_message2))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
    )
}
