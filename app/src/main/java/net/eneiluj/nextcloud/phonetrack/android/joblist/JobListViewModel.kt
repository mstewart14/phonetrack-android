package net.eneiluj.nextcloud.phonetrack.android.joblist

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import com.nextcloud.android.sso.helper.SingleAccountHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.LogjobsListViewActivity
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.SessionServerSyncHelper
import net.eneiluj.nextcloud.phonetrack.service.BatterySaver
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.util.Gpx
import net.eneiluj.nextcloud.phonetrack.util.GpxRange
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Set once the question about Auto start has been answered. */
internal const val PREF_AUTOSTART_ASKED = "autostartAsked"

/** The Nextcloud account as the drawer shows it. */
data class AccountInfo(val label: String?, val avatar: ImageBitmap?)

/** Jobs that can't send because their address is plain HTTP that isn't allowed. */
data class HttpPaused(val count: Int, val firstLabel: String?, val firstJobId: Long?)

/** A job's info dialog: one line per fact, with its icon. */
data class JobInfo(val id: Long, val title: String, val lines: List<Pair<Int, String>>)

/** Jobs asked to be deleted, waiting for the answer about trust they leave unused. */
data class PendingDelete(val ids: List<Long>, val forgettable: Forgettable)

sealed interface JobListEvent {
    data class Message(val text: String) : JobListEvent
    data class Deleted(val count: Int, val undo: () -> Unit) : JobListEvent
}

/**
 * The job list's state and actions. Database work runs off the main thread; [refresh]
 * reloads everything the screen shows.
 */
class JobListViewModel(app: Application) : AndroidViewModel(app) {

    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val trust = TrustCleanup(TrustedCertificates.get(app), AllowedHttpAddresses.get(app))

    var filter by mutableStateOf(JobFilter.ALL)
        private set

    /** Null when not searching. */
    var query by mutableStateOf<String?>(null)
        private set

    var rows by mutableStateOf<List<JobRow>?>(null)
        private set

    var counts by mutableStateOf(JobCounts())
        private set

    var showSent by mutableStateOf(false)
        private set

    var httpPaused by mutableStateOf<HttpPaused?>(null)
        private set

    /** What Battery Saver does now to the jobs that are on; null if nothing. */
    var batterySaver by mutableStateOf<BatterySaver.Effect?>(null)
        private set

    var account by mutableStateOf(AccountInfo(null, null))
        private set

    var selected by mutableStateOf<Set<Long>>(emptySet())
        private set

    var info by mutableStateOf<JobInfo?>(null)
        private set

    var pendingDelete by mutableStateOf<PendingDelete?>(null)
        private set

    /** Ask whether logging should start by itself after a restart; see [answerAutostart]. */
    var askAutostart by mutableStateOf(false)
        private set

    private val eventChannel = Channel<JobListEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    private var loading: Job? = null

    fun select(filter: JobFilter) {
        this.filter = filter
        refresh()
    }

    fun search(query: String?) {
        this.query = query
        refresh()
    }

    fun refresh() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val q = query?.takeIf { it.isNotBlank() }
            val f = filter
            val infoId = info?.id
            val state = withContext(Dispatchers.IO) {
                val all = db.logjobs
                val shown = db.searchLogjobs(q).filter(f::matches)
                Loaded(
                    shown.map(::row),
                    JobCounts.of(all),
                    paused(all),
                    BatterySaver.effect(getApplication(), all.filter { it.isEnabled }.map { it.id }),
                    infoId?.let(::infoOf),
                )
            }
            rows = state.rows
            counts = state.counts
            httpPaused = state.paused
            batterySaver = state.batterySaver
            askAutostart = state.counts.enabled > 0 && !autostart && !prefs.getBoolean(PREF_AUTOSTART_ASKED, false)
            if (info != null) info = state.info
            showSent = prefs.getBoolean(getApplication<Application>().getString(R.string.pref_key_shownbsynced), false)
            selected = selected.filterTo(mutableSetOf()) { id -> state.rows.any { it.id == id } }
        }
    }

    private val autostartKey = app.getString(R.string.pref_key_autostart)
    private val autostart get() = prefs.getBoolean(autostartKey, false)

    /**
     * A job that's on doesn't log after a restart unless Auto start is on, and nothing shows
     * it. Asked once, when there's a job on; after that it's in the settings.
     */
    fun answerAutostart(yes: Boolean) {
        askAutostart = false
        prefs.edit {
            putBoolean(PREF_AUTOSTART_ASKED, true)
            if (yes) putBoolean(autostartKey, true)
        }
    }

    private class Loaded(
        val rows: List<JobRow>, val counts: JobCounts, val paused: HttpPaused?, val batterySaver: BatterySaver.Effect?, val info: JobInfo?,
    )

    private fun row(job: DBLogjob) = JobRow(
        id = job.id,
        title = job.title,
        subtitle = subtitleOf(job),
        kind = kindOf(job),
        enabled = job.isEnabled,
        located = job.isEnabled && db.getLastLocTimestamp(job.id) >= db.getLastActivationGpsTimestamp(job.id),
        pending = db.getLogjobLocationNotSyncedCount(job.id),
        sent = job.nbSync,
    )

    /** HTTPS only: jobs (and the account) on plain HTTP that isn't allowed can't send. */
    private fun paused(jobs: List<DBLogjob>): HttpPaused? {
        val allowed = AllowedHttpAddresses.get(getApplication())
        val pausedJobs = jobs.filter { AllowedHttpAddresses.isHttp(it.url) && !allowed.isAllowed(it.url.trim()) }
        val accountUrl = if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) null
        else prefs.getString(SettingsActivity.SETTINGS_URL, null)
        val accountPaused = AllowedHttpAddresses.isHttp(accountUrl) && !allowed.isAllowed(accountUrl!!.trim())
        val count = pausedJobs.size + if (accountPaused) 1 else 0
        if (count == 0) return null
        return if (accountPaused) HttpPaused(count, null, null) else HttpPaused(count, pausedJobs[0].title, pausedJobs[0].id)
    }

    fun loadAccount() {
        viewModelScope.launch {
            account = withContext(Dispatchers.IO) { accountInfo() }
        }
    }

    private fun accountInfo(): AccountInfo {
        val app = getApplication<Application>()
        if (!SessionServerSyncHelper.isNextcloudAccountConfigured(app)) return AccountInfo(null, null)
        fun shortUrl(url: String?) = url.orEmpty().replace(Regex("/+$"), "").replace(Regex("^https?://"), "")
        val label = if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            try {
                val sso = SingleAccountHelper.getCurrentSingleSignOnAccount(app)
                "${sso.userId}@${shortUrl(sso.url)}"
            } catch (e: Exception) {
                "error@error"
            }
        } else {
            prefs.getString(SettingsActivity.SETTINGS_USERNAME, "") + "@" + shortUrl(prefs.getString(SettingsActivity.SETTINGS_URL, ""))
        }
        val avatar = try {
            prefs.getString(app.getString(R.string.pref_key_avatar), "")?.takeIf { it.isNotEmpty() }?.let {
                val bytes = Base64.decode(it, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
        } catch (e: Exception) {
            null
        }
        return AccountInfo(label, avatar)
    }

    // selection

    fun toggleSelected(id: Long) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun clearSelection() {
        selected = emptySet()
    }

    // toggling and deleting

    fun toggle(id: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val job = db.getLogjob(id) ?: return@withContext
                val reset = prefs.getBoolean(getApplication<Application>().getString(R.string.pref_key_reset_stats), false)
                db.toggleEnabled(job, reset)
            }
            notifyLoggerService(id)
            refresh()
        }
    }

    /**
     * Deletes the jobs, except enabled ones (they're refused, as before). When that leaves a
     * trusted certificate or allowed HTTP address unused, asks first ([pendingDelete]).
     */
    fun requestDelete(ids: Collection<Long>) {
        viewModelScope.launch {
            val (deletable, refused, forgettable) = withContext(Dispatchers.IO) {
                val jobs = ids.mapNotNull { db.getLogjob(it) }
                val (enabled, off) = jobs.partition { it.isEnabled }
                val remaining = db.logjobs.filter { job -> off.none { it.id == job.id } }
                val used = remaining.map { it.url } + accountUrls()
                Triple(off.map { it.id }, enabled.isNotEmpty(), trust.forgettable(off.map { it.url }, used))
            }
            if (refused) message(R.string.logjob_delete_active_impossible)
            clearSelection()
            if (deletable.isEmpty()) return@launch
            if (forgettable.isEmpty) delete(deletable, null) else pendingDelete = PendingDelete(deletable, forgettable)
        }
    }

    /** The answer to [pendingDelete]: delete, and forget the unused trust if [forget]. Null cancels. */
    fun answerDelete(forget: Boolean?) {
        val pending = pendingDelete ?: return
        pendingDelete = null
        if (forget != null) delete(pending.ids, pending.forgettable.takeIf { forget })
    }

    private fun delete(ids: List<Long>, forget: Forgettable?) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val saved = ids.mapNotNull { id -> db.getLogjob(id)?.let { it to db.getLocationsOfLogjob(id) } }
                saved.forEach { db.deleteLogjob(it.first.id) }
                Deleted(saved, forget?.let(trust::forget))
            }
            deleted.jobs.forEach { notifyLoggerService(it.first.id) }
            refresh()
            eventChannel.send(JobListEvent.Deleted(deleted.jobs.size) { undo(deleted) })
        }
    }

    private class Deleted(val jobs: List<Pair<DBLogjob, List<DBLogjobLocation>>>, val forgotten: TrustCleanup.Forgotten?)

    private fun undo(deleted: Deleted) {
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) {
                deleted.forgotten?.let(trust::restore)
                deleted.jobs.map { (job, locations) ->
                    db.addLogjob(job).also { locations.forEach(db::addLocation) }
                }
            }
            restored.forEach(::notifyLoggerService)
            refresh()
            message(R.string.action_logjob_restored)
        }
    }

    private fun accountUrls(): List<String> = listOfNotNull(
        prefs.getString(SettingsActivity.SETTINGS_URL, null),
        prefs.getString(SettingsActivity.SETTINGS_SSO_URL, null),
    )

    private fun notifyLoggerService(id: Long) {
        val app = getApplication<Application>()
        app.startService(
            Intent(app, LoggerService::class.java)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
                .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, id),
        )
    }

    private suspend fun message(text: Int) {
        eventChannel.send(JobListEvent.Message(getApplication<Application>().getString(text)))
    }

    // GPX export

    /**
     * The file name to offer for a job's GPX file, or null (with a message) if it has no
     * positions on the phone in [range].
     */
    suspend fun gpxFileName(id: Long, range: GpxRange): String? {
        val job = withContext(Dispatchers.IO) {
            db.getLogjob(id)?.takeIf { gpxPoints(id, range).isNotEmpty() }
        }
        if (job == null) {
            message(R.string.gpx_nothing)
            return null
        }
        return Gpx.fileName(job.title)
    }

    private fun gpxPoints(id: Long, range: GpxRange) =
        range.select(db.getLocationsOfLogjob(id), System.currentTimeMillis() / 1000)

    /** Writes the positions of job [id] in [range] to [uri], a file the user picked. */
    fun exportGpx(id: Long, range: GpxRange, uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val count = withContext(Dispatchers.IO) {
                val job = db.getLogjob(id) ?: return@withContext null
                val points = gpxPoints(id, range)
                try {
                    // "wt": replace the file if the user picked an existing one
                    app.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { Gpx.write(it, job.title, points) }
                        ?: return@withContext null
                    points.size
                } catch (e: Exception) {
                    SystemLogger.e(TAG, "GPX export failed: ${e.javaClass.simpleName}")
                    null
                }
            }
            if (count == null) message(R.string.gpx_failed)
            else eventChannel.send(JobListEvent.Message(app.resources.getQuantityString(R.plurals.gpx_exported, count, count)))
        }
    }

    // info dialog

    fun showInfo(id: Long) {
        viewModelScope.launch {
            info = withContext(Dispatchers.IO) { infoOf(id) }
        }
    }

    fun closeInfo() {
        info = null
    }

    fun resetRun(id: Long) {
        info = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.resetLogjobCurrentRun(id) }
            refresh()
        }
    }

    private fun infoOf(id: Long): JobInfo? {
        val c = getApplication<Application>()
        val job = db.getLogjob(id) ?: return null
        val now = System.currentTimeMillis() / 1000
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.ROOT)
        fun ago(ts: Long) = SupportUtil.formatDuration(now - ts, c)
        fun date(ts: Long) = format.format(Date(ts * 1000))

        val run = db.getCurrentRunLocationsOfLogjob(id)
        val distance = run.zipWithNext { a, b ->
            SupportUtil.distance(a.lat, b.lat, a.lon, b.lon, a.altitude, b.altitude)
        }.sum()
        val duration = if (run.size > 1) run.last().timestamp - run.first().timestamp else 0
        val lastLoc = db.getLastLocTimestamp(id)
        val lastSync = db.getLastSyncTimestamp(id)
        val lastError = db.getLastSyncError(id)
        val activated = db.getLastActivationSystemTimestamp(id)

        val lines = buildList {
            if (run.isNotEmpty()) add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_nbpoints, run.size))
            if (distance != 0.0) add(R.drawable.ic_length_grey_24dp to c.getString(R.string.logjob_info_distance, SupportUtil.formatDistance(distance)))
            if (duration != 0L) add(R.drawable.ic_timer_grey_24dp to c.getString(R.string.logjob_info_duration, SupportUtil.formatDuration(duration, c)))
            if (job.isEnabled) add(R.drawable.ic_power_grey_24dp to c.getString(R.string.logjob_info_last_activation, ago(activated), date(activated)))
            if (lastLoc != 0L && run.isNotEmpty()) add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_lastloc, ago(lastLoc), date(lastLoc)))
            add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_nbsync, job.nbSync))
            if (lastSync != 0L && job.nbSync > 0) add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_lastsync, ago(lastSync), date(lastSync)))
            add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_nbnotsync, db.getLogjobLocationNotSyncedCount(id)))
            if (lastError.timestamp != 0L) {
                add(R.drawable.ic_phonetrack_grey_24dp to c.getString(R.string.logjob_info_lastsync_error, ago(lastError.timestamp), date(lastError.timestamp), lastError.message))
            }
        }
        return JobInfo(id, job.title, lines)
    }

    // map

    /** The sessions the map can show, for the drawer's Map. */
    suspend fun sessions(): List<DBSession> = withContext(Dispatchers.IO) { db.sessions }


    private companion object {
        const val TAG = "JobListViewModel"
    }
}
