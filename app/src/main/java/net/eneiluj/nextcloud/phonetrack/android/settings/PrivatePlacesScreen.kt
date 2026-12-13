package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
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
                ActionRow(R.drawable.ic_location_off_grey_24dp, place.name, stringResource(R.string.private_place_metres, place.radius)) {
                    editing = place.id
                }
            }
            // room for the button over the last row
            Box(Modifier.padding(bottom = 88.dp))
        }
    }
}

/** A place on a map: the circle stays at the map's centre while the map moves under it. */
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
    var step by rememberSaveable { mutableIntStateOf(radiusStep(place?.radius ?: PrivatePlace.DEFAULT_RADIUS)) }
    val radius = PLACE_RADII[step]
    var centre by remember { mutableStateOf(place?.let { it.lat to it.lon }) }
    var confirmDelete by remember { mutableStateOf(false) }

    val map = remember {
        TrackMap(context, place?.let { Camera(it.lat, it.lon, PLACE_ZOOM, 0f) }).apply {
            apply(MapOptions(myPosition = true, followMe = false, autoZoom = false, rotation = false, layer = savedLayer(context)))
            showPlaces(others)
            if (place == null) centreOnMeWhenKnown()
        }
    }
    LifecycleResumeEffect(map) {
        map.onResume()
        onPauseOrDispose { map.onPause() }
    }
    DisposableEffect(map) { onDispose { map.onDestroy() } }
    LaunchedEffect(radius) { map.followCentre(radius) { centre = it.latitude to it.longitude } }

    val canSave = name.isNotBlank() && centre != null
    PhoneTrackScaffold(
        title = stringResource(if (place == null) R.string.private_place_new else R.string.private_place_edit),
        onBack = onBack,
        actions = {
            if (onDelete != null) BarAction(R.drawable.ic_delete_grey_24dp, stringResource(R.string.menu_delete)) { confirmDelete = true }
            TextButton(
                enabled = canSave,
                onClick = {
                    val (lat, lon) = centre ?: return@TextButton
                    onSave(PrivatePlace(place?.id ?: 0, name.trim(), lat, lon, radius))
                },
                modifier = Modifier.testTag("save-place"),
            ) { Text(stringResource(R.string.private_place_save)) }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(factory = { map.view }, modifier = Modifier.fillMaxSize().testTag("place-map"))
                Crosshair(Modifier.align(Alignment.Center))
                val unknown = stringResource(R.string.private_place_no_position)
                SmallFloatingActionButton(
                    onClick = { if (!map.centreOnMe()) Toast.makeText(context, unknown, Toast.LENGTH_SHORT).show() },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_crosshairs_gps_grey_24dp), contentDescription = stringResource(R.string.private_place_my_position))
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    stringResource(R.string.private_place_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.private_place_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("place-name"),
                )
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
