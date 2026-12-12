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
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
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
    /** The points drawn as its line (after the time filter), thinned if there are many. */
    val line: List<BasicLocation>,
    /** How many points it has (after the time filter). */
    val count: Int,
    /** Ticked in the drawer: on the map when it has points inside the time filter. */
    val shown: Boolean,
    /** Drawn on the map: shown, or chosen in the drawer even with no recent points. */
    val onMap: Boolean,
)

/** Where the map was looking, kept across screen rotation. */
data class Camera(val latitude: Double, val longitude: Double, val zoom: Double, val orientation: Float)

data class MapState(
    val title: String = "",
    /** The session or job no longer exists: the screen closes. */
    val missing: Boolean = false,
    /** Opened from a job: that job's points, unless [wholeSession]. */
    val jobMap: Boolean = false,
    /** A job map whose job logs to a session here, so it can show the whole session. */
    val canShowSession: Boolean = false,
    /** A job map showing its whole session. Not remembered: a job map opens with just the job. */
    val wholeSession: Boolean = false,
    /** Session maps show only this phone's points (remembered for all sessions). */
    val phoneOnly: Boolean = false,
    /** Sorted by name. */
    val devices: List<DeviceView> = emptyList(),
    /** The device in front and zoomed to, or null for all. */
    val selected: String? = null,
    val frequency: Int = DEFAULT_FREQUENCY,
    val lastMinutes: Int = DEFAULT_LAST_MINUTES,
    val options: MapOptions = MapOptions(),
    /** Goes up each time the map should zoom to the devices. */
    val zoomRequest: Int = 0,
    /** History is being fetched. */
    val loading: Boolean = false,
    /** How far back (seconds) it has come so far. */
    val loadedBackTo: Long? = null,
    /** There's a lot of history (this many points so far): the user is asked whether to go on. */
    val askMore: Int? = null,
    /** Older points than these are left out. */
    val incomplete: Boolean = false,
    /** A message to show once (a string resource), or null. */
    val message: Int? = null,
) {
    /** Only points stored on this phone: nothing is asked of the server. */
    val phoneView: Boolean get() = if (jobMap && !wholeSession) true else phoneOnly

    companion object {
        const val DEFAULT_FREQUENCY = 15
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
    private var job: DBLogjob? = null
    private var opened = false
    private val data = MapData(windowStart(state.lastMinutes))
    private val hidden = HashSet<String>()
    private var polling: Job? = null

    /**
     * Loads a session ([jobId] 0) or a job, and the job's session if it has one here, once; later
     * calls (after a rotation) keep what's loaded. [wholeSession] opens a job map on its session.
     */
    fun open(sessionId: Long, jobId: Long = 0, wholeSession: Boolean = false) {
        if (opened) return
        opened = true
        viewModelScope.launch {
            val (foundJob, foundSession) = withContext(Dispatchers.IO) {
                if (jobId == 0L) {
                    null to db.getSession(sessionId)
                } else {
                    val found = db.getLogjob(jobId)
                    found to found?.let(::sessionOf)
                }
            }
            if (if (jobId == 0L) foundSession == null else foundJob == null) {
                state = state.copy(missing = true)
                return@launch
            }
            job = foundJob
            session = foundSession
            val whole = foundJob != null && foundSession != null && wholeSession
            state = state.copy(
                jobMap = foundJob != null,
                canShowSession = foundJob != null && foundSession != null,
                wholeSession = whole,
                selected = if (whole) jobDevice() else null,
            )
            state = state.copy(title = title())
            if (polling != null) restartPolling()
        }
    }

    /** The session a job logs to, if it's one of the account's sessions here. */
    private fun sessionOf(job: DBLogjob): DBSession? {
        if (!job.isPhonetrack || job.token.isEmpty() || !db.phonetrackServerSyncHelper.isAccountUrl(job.url)) return null
        return db.sessions.firstOrNull { it.token == job.token }
    }

    /** The name the job's points go under: its device name, or its title when it has none (custom jobs). */
    private fun jobDevice(): String? = job?.let { it.deviceName.ifEmpty { it.title } }

    private fun title(): String = if (state.jobMap && !state.wholeSession) job?.title.orEmpty() else session?.name.orEmpty()

    /** Shows the job's whole session (true) or just the job. */
    fun setWholeSession(on: Boolean) {
        if (!state.canShowSession || on == state.wholeSession) return
        state = state.copy(wholeSession = on, selected = if (on) jobDevice() else null)
        state = state.copy(title = title())
        startOver()
    }

    /** Session maps: only this phone's points (true), or the server's too. Remembered. */
    fun setPhoneOnly(on: Boolean) {
        if (on == state.phoneOnly) return
        prefs.edit { putBoolean(PREF_PHONE_ONLY, on) }
        val changesView = !state.jobMap || state.wholeSession
        state = state.copy(phoneOnly = on)
        if (changesView) startOver()
    }

    /** Forgets what's on the map and reads it again for what it now shows. */
    private fun startOver() {
        data.reset()
        state = state.copy(devices = emptyList(), askMore = null, incomplete = false, loading = false, loadedBackTo = null)
        // a running server request is cancelled with it, so its points don't come in
        if (polling != null) restartPolling()
    }

    /** Fetches now and then every [MapState.frequency] seconds, while the screen is visible. */
    fun startPolling() {
        if (polling != null) return
        polling = viewModelScope.launch {
            while (isActive) {
                if (session != null || job != null) {
                    readLocal()
                    if (!state.phoneView) readServer()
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
        if (session != null || job != null) viewModelScope.launch { readLocal() }
    }

    /** The points stored on this phone for what the map shows: the job's, or those of this phone's jobs that log to the session. */
    private suspend fun readLocal() {
        val generation = data.generation
        val job = job
        val session = session
        val onlyJob = state.jobMap && !state.wholeSession
        // the phone's points are all there is: read as many as the map keeps
        val limit = if (state.phoneView) MapData.MAX_POINTS else MapData.ASK_AT
        val local = withContext(Dispatchers.IO) {
            val helper = db.phonetrackServerSyncHelper
            val jobs = when {
                onlyJob && job != null -> listOf(job)
                session != null -> db.logjobs.filter { it.isPhonetrack && it.token == session.token && helper.isAccountUrl(it.url) }
                else -> emptyList()
            }
            // only what's new: this runs at every point logged
            jobs.associateWith { db.getNewestLocationsOfLogjob(it.id, data.localSince(it.id), limit).toList<BasicLocation>() }
        }
        // the time filter or the view was changed meanwhile: these may not be what it needs
        if (data.generation != generation) return
        var changed = false
        for ((found, points) in local) {
            val device = if (found.id == job?.id) jobDevice().orEmpty() else found.deviceName
            if (data.addLocal(found.id, device, points)) changed = true
        }
        if (changed) publish()
    }

    /** Gets the history for the time filter if it isn't in yet, otherwise only the server's new points. */
    private suspend fun readServer() {
        val session = session ?: return
        if (data.historyLoaded || state.askMore != null) {
            catchUp(session)
        } else if (loadHistory(session)) {
            data.markHistoryLoaded()
        }
    }

    /**
     * Fetches the points since the time filter's start (or all of them) a page at a time; with a
     * filter, first each device's newest point, so devices with nothing recent still show. Goes on
     * where it left off. False if it isn't done: a request failed, or the user has to be asked.
     */
    private suspend fun loadHistory(session: DBSession): Boolean {
        try {
            if (data.windowStart != null && data.historyOffset == 0) fetch(session, null, 1, 0) ?: return false
            while (true) {
                when (data.nextStep()) {
                    HistoryStep.FETCH -> Unit
                    HistoryStep.ASK -> {
                        state = state.copy(askMore = data.size)
                        return false
                    }
                    HistoryStep.FULL -> {
                        state = state.copy(incomplete = true)
                        return true
                    }
                }
                state = state.copy(loading = true, loadedBackTo = data.historyBackTo)
                // zooming at every page would keep the map moving
                val page = fetch(session, data.windowStart, MapData.PAGE, data.historyOffset, zoom = data.historyOffset == 0)
                    ?: return false
                when (data.pageLoaded(page)) {
                    MapData.Page.MORE -> Unit
                    MapData.Page.LAST -> return true
                    MapData.Page.REPEATED -> {
                        SystemLogger.e(TAG, "the server sent the same page of history again")
                        state = state.copy(incomplete = true)
                        return true
                    }
                }
            }
        } finally {
            // the newest of a long history are in since the first page; now show all of it
            if (data.historyOffset > MapData.PAGE && state.options.autoZoom) zoomToDevices()
            state = state.copy(loading = false)
        }
    }

    /** Fetches what's new, a page at a time: there may be a lot after the screen was away. */
    private suspend fun catchUp(session: DBSession) {
        val since = data.nextTsmin
        data.catchUpFrom = since
        var offset = 0
        do {
            val page = fetch(session, since, MapData.PAGE, offset) ?: return
            offset += MapData.PAGE
        } while (offset < MapData.MAX_POINTS && page.values.any { it.size >= MapData.PAGE })
        data.catchUpFrom = null
    }

    /** One request for the session's points; adds and shows them. Null if it failed. */
    private suspend fun fetch(session: DBSession, tsmin: Long?, limit: Int, offset: Int, zoom: Boolean = true): Map<String, List<BasicLocation>>? {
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
        if (data.addServer(reply.first, reply.second)) publish(zoom && state.options.autoZoom)
        return reply.first
    }

    /** The answer to [MapState.askMore]. */
    fun loadMore(yes: Boolean) {
        state = state.copy(askMore = null, incomplete = !yes)
        if (yes) {
            data.keepGoing = true
            if (polling != null) restartPolling()
        } else {
            data.markHistoryLoaded()
        }
    }

    private fun publish(zoom: Boolean = state.options.autoZoom) {
        val now = System.currentTimeMillis() / 1000
        val names = data.deviceNames.filter { data.points(it).isNotEmpty() }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        val colors = MapData.colors(names, ::chosenColor, data::color)
        val devices = names.map { name ->
            val points = data.points(name)
            val recent = MapData.recent(points, state.lastMinutes, now)
            val shown = name !in hidden && recent.isNotEmpty()
            DeviceView(
                name, colors.getValue(name), chosenColor(name) != null, points.last(), MapData.thin(recent), recent.size, shown,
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

    /** The colour picked on this phone for [device] in this session (or this job), if any. */
    private fun chosenColor(device: String): String? = colorKey(device)?.let { prefs.getString(it, null) }

    /**
     * Picks [device]'s colour: shown here at once, then saved on the server so every app shows
     * it. Where that can't be done (a session shared with this user, or no connection) only
     * this phone keeps it. Null drops this phone's own choice, going back to the server's
     * colour or an automatic one. With only the phone's points on the map, the server isn't
     * asked, and this phone keeps the colour.
     */
    fun chooseColor(device: String, color: String?) {
        val key = colorKey(device) ?: return
        prefs.edit { if (color == null) remove(key) else putString(key, color) }
        publish(zoom = false)
        val session = session
        if (color == null || session == null || state.phoneView) return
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

    /** A device of the session keeps its colour on both maps; a job without a session has its own. */
    private fun colorKey(device: String): String? = session?.let { "$PREF_COLOR${it.token}_$device" }
        ?: job?.let { "$PREF_COLOR$JOB_COLOR${it.id}" }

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

    fun setLastMinutes(minutes: Int) {
        val value = minutes.coerceAtLeast(0)
        prefs.edit { putInt(PREF_LAST_MINUTES, value) }
        state = state.copy(lastMinutes = value)
        val refetch = data.changeWindow(windowStart(value))
        if (refetch) state = state.copy(askMore = null, incomplete = false)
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
            phoneOnly = prefs.getBoolean(PREF_PHONE_ONLY, false),
            frequency = frequency,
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
        const val PREF_LAST_MINUTES = "map_last_min"
        const val PREF_MY_POSITION = "map_myposition"
        const val PREF_FOLLOW_ME = "map_followme"
        const val PREF_AUTO_ZOOM = "map_autozoom"
        const val PREF_ROTATION = "map_allow_rotation"
        const val PREF_LAYER = "map_selected_layer"
        const val PREF_PHONE_ONLY = "map_phone_only"
        /** Followed by the session token, "_" and the device name. */
        const val PREF_COLOR = "map_color_"
        /** After [PREF_COLOR], then the job id: the colour of a job that logs to no session here. */
        private const val JOB_COLOR = "job_"
    }
}
