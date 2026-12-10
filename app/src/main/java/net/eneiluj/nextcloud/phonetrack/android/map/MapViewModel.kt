package net.eneiluj.nextcloud.phonetrack.android.map

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.util.IGetLastPosCallback
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import kotlin.coroutines.resume

/** One device on the map. */
data class DeviceView(
    val name: String,
    /** Its colour ("#rrggbb"): chosen on this phone, the server's, or an automatic one. */
    val color: String,
    /** The colour was chosen on this phone (and can be set back to automatic). */
    val colorChosen: Boolean,
    /** Its newest point, where the marker is. */
    val last: BasicLocation,
    /** The points drawn as its line (after the time filter). */
    val line: List<BasicLocation>,
    /** Ticked in the drawer: on the map when it has points inside the time filter. */
    val shown: Boolean,
    /** Drawn on the map: shown, or chosen in the drawer even with no recent points. */
    val onMap: Boolean,
)

/** Where the map was looking, kept across screen rotation. */
data class Camera(val latitude: Double, val longitude: Double, val zoom: Double, val orientation: Float)

data class MapState(
    val title: String = "",
    /** The session no longer exists: the screen closes. */
    val missing: Boolean = false,
    /** Sorted by name. */
    val devices: List<DeviceView> = emptyList(),
    /** The device in front and zoomed to, or null for all. */
    val selected: String? = null,
    val frequency: Int = DEFAULT_FREQUENCY,
    val limit: Int = DEFAULT_LIMIT,
    val lastMinutes: Int = DEFAULT_LAST_MINUTES,
    val options: MapOptions = MapOptions(),
    /** Goes up each time the map should zoom to the devices. */
    val zoomRequest: Int = 0,
) {
    companion object {
        const val DEFAULT_FREQUENCY = 15
        const val DEFAULT_LIMIT = 300
        const val DEFAULT_LAST_MINUTES = 0 // 0 = all points
    }
}

class MapViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(app)
    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)

    var state by mutableStateOf(readSettings())
        private set

    /** Saved when the screen goes away, so a rotation doesn't lose the view. */
    var camera: Camera? = null

    private var session: DBSession? = null
    private var sessionId = 0L
    private val data = MapData(state.limit)
    private val hidden = HashSet<String>()
    private var polling: Job? = null

    /** Loads the session once; later calls (after a rotation) keep what's loaded. */
    fun open(id: Long) {
        if (id == sessionId) return
        sessionId = id
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { db.getSession(id) }
            if (found == null) {
                state = state.copy(missing = true)
            } else {
                session = found
                state = state.copy(title = found.name)
                if (polling != null) restartPolling()
            }
        }
    }

    /** Fetches now and then every [MapState.frequency] seconds, while the screen is visible. */
    fun startPolling() {
        if (polling != null) return
        polling = viewModelScope.launch {
            while (isActive) {
                if (session != null) {
                    readLocal()
                    readServer()
                }
                delay(state.frequency * 1000L)
            }
        }
    }

    fun stopPolling() {
        polling?.cancel()
        polling = null
    }

    private fun restartPolling() {
        stopPolling()
        startPolling()
    }

    /** This phone logged a point: show it without waiting for the next fetch. */
    fun localPointAdded() {
        if (session != null) viewModelScope.launch { readLocal() }
    }

    /** The points of this phone's jobs that log to this session, not all sent yet. */
    private suspend fun readLocal() {
        val session = session ?: return
        val local = withContext(Dispatchers.IO) {
            val helper = db.phonetrackServerSyncHelper
            db.logjobs
                .filter { it.isPhonetrack && it.token == session.token && helper.isAccountUrl(it.url) }
                .map { it.deviceName to db.getLocationsOfLogjob(it.id).toList<BasicLocation>() }
        }
        var changed = false
        for ((device, points) in local) if (data.addLocal(device, points)) changed = true
        if (changed) publish()
    }

    private suspend fun readServer() {
        val session = session ?: return
        val reply = suspendCancellableCoroutine { cont ->
            val callback = IGetLastPosCallback { locations, colors, message ->
                if (!message.isNullOrEmpty()) SystemLogger.d(TAG, "positions: $message")
                if (cont.isActive) cont.resume(locations.orEmpty() to colors.orEmpty())
            }
            val started = db.phonetrackServerSyncHelper
                .getSessionPositions(session, data.nextTsmin, data.limit.toLong(), callback)
            if (!started) cont.resume(emptyMap<String, List<BasicLocation>>() to emptyMap())
        }
        if (data.addServer(reply.first, reply.second)) publish()
    }

    private fun publish(zoom: Boolean = state.options.autoZoom) {
        val now = System.currentTimeMillis() / 1000
        val names = data.deviceNames.filter { data.points(it).isNotEmpty() }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        val colors = MapData.colors(names, ::chosenColor, data::color)
        val devices = names.map { name ->
            val points = data.points(name)
            val line = MapData.recent(points, state.lastMinutes, now)
            val shown = name !in hidden && line.isNotEmpty()
            DeviceView(
                name, colors.getValue(name), chosenColor(name) != null, points.last(), line, shown,
                onMap = shown || name == state.selected,
            )
        }
        val selected = state.selected?.takeIf { name -> devices.any { it.name == name } }
        state = state.copy(
            devices = devices,
            selected = selected,
            zoomRequest = if (zoom) state.zoomRequest + 1 else state.zoomRequest,
        )
    }

    /** Puts [device] in front (null = all) and zooms to it. */
    fun select(device: String?) {
        state = state.copy(selected = device)
        publish(zoom = true)
    }

    fun zoomToDevices() {
        state = state.copy(zoomRequest = state.zoomRequest + 1)
    }

    /** Shows or hides a device (its line and marker). */
    fun toggleDevice(device: String) {
        if (!hidden.remove(device)) hidden.add(device)
        publish(zoom = false)
    }

    /** Hides every device if any is shown, else shows them all. */
    fun toggleAllDevices() {
        if (state.devices.any { it.shown }) hidden.addAll(data.deviceNames) else hidden.clear()
        publish(zoom = false)
    }

    /** The colour picked on this phone for [device] in this session, if any. */
    private fun chosenColor(device: String): String? =
        session?.let { prefs.getString(colorKey(it, device), null) }

    /** Picks [device]'s colour on this phone; null goes back to the server's or an automatic one. */
    fun chooseColor(device: String, color: String?) {
        val session = session ?: return
        prefs.edit { if (color == null) remove(colorKey(session, device)) else putString(colorKey(session, device), color) }
        publish(zoom = false)
    }

    private fun colorKey(session: DBSession, device: String) = "$PREF_COLOR${session.token}_$device"

    fun thunderforestKey(): String? = MapLayers.thunderforestKey(getApplication())

    /** Saves the key (null removes it); without one, OpenCycleMap is no longer offered. */
    fun setThunderforestKey(key: String?) {
        val value = key?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit { if (value == null) remove(MapLayers.PREF_THUNDERFOREST_KEY) else putString(MapLayers.PREF_THUNDERFOREST_KEY, value) }
        if (value == null && state.options.layer == MapLayers.OPEN_CYCLE_MAP) {
            changeOptions { it.copy(layer = MapOptions.DEFAULT_LAYER) }
        }
    }

    fun setFrequency(seconds: Int) {
        if (seconds <= 0) return
        prefs.edit { putInt(PREF_FREQUENCY, seconds) }
        state = state.copy(frequency = seconds)
        if (polling != null) restartPolling()
    }

    fun setLimit(points: Int) {
        if (points <= 0) return
        prefs.edit { putInt(PREF_LIMIT, points) }
        val more = points > data.limit
        data.changeLimit(points)
        state = state.copy(limit = points)
        publish(zoom = false)
        // a higher limit fetches the history again
        if (more && polling != null) restartPolling()
    }

    fun setLastMinutes(minutes: Int) {
        val value = minutes.coerceAtLeast(0)
        prefs.edit { putInt(PREF_LAST_MINUTES, value) }
        state = state.copy(lastMinutes = value)
        publish(zoom = false)
    }

    fun changeOptions(change: (MapOptions) -> MapOptions) {
        val options = change(state.options)
        prefs.edit {
            putBoolean(PREF_MY_POSITION, options.myPosition)
            putBoolean(PREF_FOLLOW_ME, options.followMe)
            putBoolean(PREF_AUTO_ZOOM, options.autoZoom)
            putBoolean(PREF_ROTATION, options.rotation)
            putString(PREF_LAYER, options.layer)
        }
        val zoomNow = options.autoZoom && !state.options.autoZoom
        state = state.copy(options = options, zoomRequest = if (zoomNow) state.zoomRequest + 1 else state.zoomRequest)
    }

    private fun readSettings(): MapState {
        // 0 was once possible and meant the default
        val frequency = prefs.getInt(PREF_FREQUENCY, MapState.DEFAULT_FREQUENCY).takeIf { it > 0 } ?: MapState.DEFAULT_FREQUENCY
        return MapState(
            frequency = frequency,
            limit = prefs.getInt(PREF_LIMIT, MapState.DEFAULT_LIMIT).coerceAtLeast(1),
            lastMinutes = prefs.getInt(PREF_LAST_MINUTES, MapState.DEFAULT_LAST_MINUTES).coerceAtLeast(0),
            options = MapOptions(
                myPosition = prefs.getBoolean(PREF_MY_POSITION, true),
                followMe = prefs.getBoolean(PREF_FOLLOW_ME, false),
                autoZoom = prefs.getBoolean(PREF_AUTO_ZOOM, true),
                rotation = prefs.getBoolean(PREF_ROTATION, false),
                // a layer can go away (offline maps deleted)
                layer = prefs.getString(PREF_LAYER, null)
                    ?.takeIf { it in MapLayers.names(getApplication()) } ?: MapOptions.DEFAULT_LAYER,
            ).consistent(),
        )
    }

    companion object {
        private const val TAG = "MapViewModel"
        const val PREF_FREQUENCY = "map_freq"
        const val PREF_LIMIT = "map_limit"
        const val PREF_LAST_MINUTES = "map_last_min"
        const val PREF_MY_POSITION = "map_myposition"
        const val PREF_FOLLOW_ME = "map_followme"
        const val PREF_AUTO_ZOOM = "map_autozoom"
        const val PREF_ROTATION = "map_allow_rotation"
        const val PREF_LAYER = "map_selected_layer"
        /** Followed by the session token, "_" and the device name. */
        const val PREF_COLOR = "map_color_"
    }
}
