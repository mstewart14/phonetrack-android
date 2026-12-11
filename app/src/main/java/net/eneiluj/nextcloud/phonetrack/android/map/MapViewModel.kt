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
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClient
import net.eneiluj.nextcloud.phonetrack.R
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
    /** A message to show once (a string resource), or null. */
    val message: Int? = null,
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
    private val data = MapData(state.limit, windowStart(state.lastMinutes))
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
        // only what the map can show: this runs at every new point
        val since = data.windowStart ?: Long.MIN_VALUE
        val keep = data.keep
        val local = withContext(Dispatchers.IO) {
            val helper = db.phonetrackServerSyncHelper
            db.logjobs
                .filter { it.isPhonetrack && it.token == session.token && helper.isAccountUrl(it.url) }
                .map { it.deviceName to db.getNewestLocationsOfLogjob(it.id, since, keep).toList<BasicLocation>() }
        }
        var changed = false
        for ((device, points) in local) if (data.addLocal(device, points)) changed = true
        if (changed) publish()
    }

    /** Gets the history for the time filter if it isn't in yet, otherwise only the server's new points. */
    private suspend fun readServer() {
        val session = session ?: return
        if (data.historyLoaded) {
            fetch(session, data.nextTsmin, data.keep, 0)
        } else if (loadHistory(session)) {
            data.markHistoryLoaded()
        }
    }

    /**
     * With no time filter, each device's newest [MapData.limit] points. With one, each device's
     * newest point (so devices with nothing recent still show), then every point since the
     * filter's start, a page at a time, up to [MapData.WINDOW_CAP]. False if a request failed.
     */
    private suspend fun loadHistory(session: DBSession): Boolean {
        val start = data.windowStart ?: return fetch(session, null, data.limit, 0) != null
        fetch(session, null, 1, 0) ?: return false
        var offset = 0
        while (offset < MapData.WINDOW_CAP) {
            val page = fetch(session, start, MapData.PAGE, offset) ?: return false
            // a device with a full page may have older points in the window
            if (page.values.none { it.size >= MapData.PAGE }) break
            offset += MapData.PAGE
        }
        return true
    }

    /** One request for the session's points; adds and shows them. Null if it failed. */
    private suspend fun fetch(session: DBSession, tsmin: Long?, limit: Int, offset: Int): Map<String, List<BasicLocation>>? {
        val reply = suspendCancellableCoroutine<Pair<Map<String, List<BasicLocation>>, Map<String, String?>>?> { cont ->
            val callback = IGetLastPosCallback { locations, colors, message ->
                if (!message.isEmpty()) SystemLogger.d(TAG, "positions: $message")
                val result = if (message.isEmpty()) locations.orEmpty() to colors.orEmpty() else null
                if (cont.isActive) cont.resume(result)
            }
            val started = db.phonetrackServerSyncHelper
                .getSessionPositions(session, tsmin, limit.toLong(), callback, offset.toLong())
            if (!started) cont.resume(null)
        } ?: return null
        if (data.addServer(reply.first, reply.second)) publish()
        return reply.first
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

    /**
     * Picks [device]'s colour: shown here at once, then saved on the server so every app shows
     * it. Where that can't be done (a session shared with this user, or no connection) only
     * this phone keeps it. Null drops this phone's own choice, going back to the server's
     * colour or an automatic one.
     */
    fun chooseColor(device: String, color: String?) {
        val session = session ?: return
        val key = colorKey(session, device)
        prefs.edit { if (color == null) remove(key) else putString(key, color) }
        publish(zoom = false)
        if (color == null) return
        if (session.isFromShare) {
            state = state.copy(message = R.string.map_color_phone_only_shared)
            return
        }
        val started = db.phonetrackServerSyncHelper.setDeviceColor(session, device, color) { saved, error ->
            when (saved) {
                PhoneTrackClient.ColorSaved.SAVED -> {
                    data.setColor(device, color)
                    // the server has it: drop this phone's copy, so a colour set elsewhere later shows here
                    if (prefs.getString(key, null) == color) prefs.edit { remove(key) }
                    publish(zoom = false)
                }
                PhoneTrackClient.ColorSaved.NOT_OWNER -> state = state.copy(message = R.string.map_color_phone_only_shared)
                else -> {
                    SystemLogger.d(TAG, "colour not saved on the server: ${saved ?: error}")
                    state = state.copy(message = R.string.map_color_phone_only)
                }
            }
        }
        if (!started) state = state.copy(message = R.string.map_color_phone_only)
    }

    fun messageShown() {
        state = state.copy(message = null)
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
        val refetch = data.changeLimit(points)
        state = state.copy(limit = points)
        publish(zoom = false)
        // a higher limit fetches the history again
        if (refetch && polling != null) restartPolling()
    }

    fun setLastMinutes(minutes: Int) {
        val value = minutes.coerceAtLeast(0)
        prefs.edit { putInt(PREF_LAST_MINUTES, value) }
        state = state.copy(lastMinutes = value)
        val refetch = data.changeWindow(windowStart(value))
        publish(zoom = false)
        // a longer filter fetches the history again
        if (refetch && polling != null) restartPolling()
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

        /** Where a time filter of [minutes] starts (seconds), or null for All. */
        fun windowStart(minutes: Int, nowSeconds: Long = System.currentTimeMillis() / 1000): Long? =
            if (minutes <= 0) null else nowSeconds - 60L * minutes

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
