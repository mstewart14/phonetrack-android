package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import net.eneiluj.nextcloud.phonetrack.model.Outlines
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import net.eneiluj.nextcloud.phonetrack.model.LatLon
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.map.Camera
import net.eneiluj.nextcloud.phonetrack.android.map.MapLayers
import net.eneiluj.nextcloud.phonetrack.android.map.MapOptions
import net.eneiluj.nextcloud.phonetrack.android.map.MapViewModel
import net.eneiluj.nextcloud.phonetrack.android.map.TrackMap
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.BarAction
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.model.PrivatePlace
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper

/** The radii a place can have, in metres: the slider steps through them. */
internal val PLACE_RADII = listOf(50, 75, 100, 150, 200, 250, 300, 400, 500, 750, 1000, 1500, 2000)

/** The step for [radius], or the nearest one. */
internal fun radiusStep(radius: Int): Int = PLACE_RADII.indices.minBy { kotlin.math.abs(PLACE_RADII[it] - radius) }

/**
 * Settings → Private places: the list, and an editor for one place. Jobs leave out positions
 * in these places (see LoggerService); each job can keep them instead.
 */
@Composable
fun PrivatePlacesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val db = remember { PhoneTrackSQLiteOpenHelper.getInstance(context) }
    val places by remember { db.watchPlaces() }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    // the place being edited: its id, NEW for a new one, null for the list
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }

    val list = places
    val editId = editing
    if (editId != null && list != null) {
        val place = list.firstOrNull { it.id == editId }
        val close = { editing = null }
        BackHandler(onBack = close)
        PlaceEditor(
            place = place,
            others = list.filter { it.id != editId },
            onBack = close,
            onSave = { saved ->
                scope.launch(Dispatchers.IO) { db.savePlace(saved) }
                close()
            },
            onDelete = place?.let { gone -> { scope.launch(Dispatchers.IO) { db.deletePlace(gone.id) }; close() } },
        )
        return
    }

    PhoneTrackScaffold(
        title = stringResource(R.string.private_places_title),
        onBack = onBack,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = NEW },
                icon = { Icon(painterResource(R.drawable.ic_add_white_24dp), contentDescription = null) },
                text = { Text(stringResource(R.string.private_places_add)) },
                modifier = Modifier.testTag("add-place"),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            Explanation(stringResource(R.string.private_places_explanation))
            if (list?.isEmpty() == true) Explanation(stringResource(R.string.private_places_empty))
            for (place in list.orEmpty()) {
                val summary = if (place.isOutline) {
                    pluralStringResource(R.plurals.private_place_outline_summary, place.outline.orEmpty().size, place.outline.orEmpty().size)
                } else {
                    stringResource(R.string.private_place_metres, place.radius)
                }
                ActionRow(R.drawable.ic_location_off_grey_24dp, place.name, summary) {
                    editing = place.id
                }
            }
            // room for the button over the last row
            Box(Modifier.padding(bottom = 88.dp))
        }
    }
}

/**
 * A place on a map, in one of two shapes: a circle that stays at the map's centre while the map
 * moves under it, or an outline drawn by tapping its corners.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlaceEditor(
    place: PrivatePlace?,
    others: List<PrivatePlace>,
    onBack: () -> Unit,
    onSave: (PrivatePlace) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(place?.name.orEmpty()) }
    var drawing by rememberSaveable { mutableStateOf(place?.isOutline == true) }
    var step by rememberSaveable { mutableIntStateOf(radiusStep(place?.radius?.takeIf { place.isOutline.not() } ?: PrivatePlace.DEFAULT_RADIUS)) }
    val radius = PLACE_RADII[step]
    var centre by remember { mutableStateOf(place?.let { it.lat to it.lon }) }
    // the outline's corners, as stored (a string survives rotation)
    var cornersText by rememberSaveable { mutableStateOf(PrivatePlace.encode(place?.outline).orEmpty()) }
    val corners = PrivatePlace.decode(cornersText).orEmpty()
    // the corner tapped (drawn bigger, for Delete corner), or -1
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    // earlier outlines, for Undo
    val history = remember { mutableStateListOf<String>() }
    fun change(new: List<LatLon>) {
        history.add(cornersText)
        cornersText = PrivatePlace.encode(new).orEmpty()
    }
    var confirmDelete by remember { mutableStateOf(false) }

    val map = remember {
        TrackMap(context, place?.let { Camera(it.lat, it.lon, PLACE_ZOOM, 0f) }).apply {
            apply(MapOptions(myPosition = true, followMe = false, autoZoom = false, rotation = false, layer = savedLayer(context)))
            showPlaces(others)
            if (place == null) centreOnMeWhenKnown() else showWhole(place)
        }
    }
    LifecycleResumeEffect(map) {
        map.onResume()
        onPauseOrDispose { map.onPause() }
    }
    DisposableEffect(map) { onDispose { map.onDestroy() } }
    LaunchedEffect(drawing, radius) {
        map.followCentre(if (drawing) null else radius) { centre = it.latitude to it.longitude }
        map.onTap(if (!drawing) null else { tapped ->
            // with a corner selected, a tap elsewhere only lets it go
            if (selected >= 0) selected = -1
            else change(Outlines.added(PrivatePlace.decode(cornersText).orEmpty(), LatLon(tapped.latitude, tapped.longitude)))
        })
    }
    LaunchedEffect(drawing, cornersText, selected) {
        map.showOutline(
            if (drawing) corners else emptyList(),
            selected.takeIf { it in corners.indices },
            if (!drawing) null else object : TrackMap.OutlineChanges {
                override fun moved(index: Int, point: LatLon) = change(Outlines.moved(corners, index, point))
                override fun inserted(edge: Int, point: LatLon) {
                    change(Outlines.inserted(corners, edge, point))
                    selected = -1
                }
                override fun selected(index: Int) {
                    selected = if (selected == index) -1 else index
                }
            },
        )
    }

    val canSave = name.isNotBlank() && if (drawing) corners.size >= 3 else centre != null
    PhoneTrackScaffold(
        title = stringResource(if (place == null) R.string.private_place_new else R.string.private_place_edit),
        onBack = onBack,
        actions = {
            if (onDelete != null) BarAction(R.drawable.ic_delete_grey_24dp, stringResource(R.string.menu_delete)) { confirmDelete = true }
            TextButton(
                enabled = canSave,
                onClick = {
                    val id = place?.id ?: 0
                    if (drawing) {
                        onSave(PrivatePlace.ofOutline(id, name.trim(), corners))
                    } else {
                        val (lat, lon) = centre ?: return@TextButton
                        onSave(PrivatePlace(id, name.trim(), lat, lon, radius))
                    }
                },
                modifier = Modifier.testTag("save-place"),
            ) { Text(stringResource(R.string.private_place_save)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            // clipped: the map view draws past its edge otherwise, under the controls below
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize().testTag("place-map"))
                if (!drawing) Crosshair(Modifier.align(Alignment.Center))
                val unknown = stringResource(R.string.private_place_no_position)
                SmallFloatingActionButton(
                    onClick = { if (!map.centreOnMe()) Toast.makeText(context, unknown, Toast.LENGTH_SHORT).show() },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_crosshairs_gps_grey_24dp), contentDescription = stringResource(R.string.private_place_my_position))
                }
            }
            // slides down out of the map's way while drawing; the tools for the shape stay
            var open by rememberSaveable { mutableStateOf(true) }
            PanelHandle(open) { open = it }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
                    Column {
                        val shapes = listOf(R.string.private_place_shape_circle, R.string.private_place_shape_outline)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            shapes.forEachIndexed { index, label ->
                                SegmentedButton(
                                    selected = drawing == (index == 1),
                                    onClick = { drawing = index == 1 },
                                    shape = SegmentedButtonDefaults.itemShape(index, shapes.size),
                                    modifier = Modifier.testTag(if (index == 1) "shape-outline" else "shape-circle"),
                                ) { Text(stringResource(label)) }
                            }
                        }
                        Text(
                            stringResource(if (drawing) R.string.private_place_hint_outline else R.string.private_place_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.private_place_name)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("place-name"),
                        )
                        if (drawing) Text(
                            pluralStringResource(R.plurals.private_place_corners, corners.size, corners.size),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                if (drawing) {
                    FlowRow(Modifier.fillMaxWidth()) {
                        TextButton(
                            enabled = selected in corners.indices,
                            onClick = {
                                change(Outlines.removed(corners, selected))
                                selected = -1
                            },
                            modifier = Modifier.testTag("delete-corner"),
                        ) { Text(stringResource(R.string.private_place_delete_corner)) }
                        TextButton(
                            enabled = history.isNotEmpty(),
                            onClick = {
                                cornersText = history.removeAt(history.lastIndex)
                                selected = -1
                            },
                            modifier = Modifier.testTag("undo-corner"),
                        ) { Text(stringResource(R.string.private_place_undo)) }
                        TextButton(
                            enabled = corners.isNotEmpty(),
                            onClick = {
                                change(emptyList())
                                selected = -1
                            },
                        ) { Text(stringResource(R.string.private_place_clear)) }
                    }
                } else {
                    val radiusText = stringResource(R.string.private_place_radius, radius)
                    Text(radiusText, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                    Slider(
                        value = step.toFloat(),
                        onValueChange = { step = it.toInt().coerceIn(PLACE_RADII.indices) },
                        valueRange = 0f..PLACE_RADII.lastIndex.toFloat(),
                        steps = PLACE_RADII.size - 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("place-radius")
                            .semantics {
                                contentDescription = radiusText
                                stateDescription = radiusText
                            },
                    )
                }
            }
        }
    }

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.private_place_delete_title, place?.name.orEmpty())) },
            text = { Text(stringResource(R.string.private_place_delete_message)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text(stringResource(R.string.menu_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.simple_cancel)) } },
        )
    }
}

/**
 * The bar along the top of the editor's controls: tap it, or swipe it down or up, to slide
 * them out of the map's way and back.
 */
@Composable
private fun PanelHandle(open: Boolean, onOpen: (Boolean) -> Unit) {
    val label = stringResource(if (open) R.string.private_place_panel_hide else R.string.private_place_panel_show)
    val threshold = with(LocalDensity.current) { 24.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier
            .fillMaxWidth()
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { dragged += it },
                onDragStarted = { dragged = 0f },
                onDragStopped = {
                    if (dragged > threshold) onOpen(false) else if (dragged < -threshold) onOpen(true)
                },
            )
            .clickable(onClickLabel = label) { onOpen(!open) }
            .semantics { contentDescription = label }
            .testTag("place-panel")
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (open) R.drawable.ic_expand_more_grey_24dp else R.drawable.ic_expand_less_grey_24dp),
            contentDescription = null,
        )
    }
}

/** A small cross at the centre of the map. */
@Composable
private fun Crosshair(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(24.dp)) {
        val stroke = 2.dp.toPx()
        drawLine(color, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), stroke)
        drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), stroke)
    }
}

@Composable
private fun Explanation(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
    )
}

/** The layer last used on the map, if it's still there. */
private fun savedLayer(context: Context): String =
    PreferenceManager.getDefaultSharedPreferences(context).getString(MapViewModel.PREF_LAYER, null)
        ?.takeIf { it in MapLayers.names(context) } ?: MapOptions.DEFAULT_LAYER

private const val NEW = 0L
private const val PLACE_ZOOM = 16.0
