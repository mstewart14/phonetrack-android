package net.eneiluj.nextcloud.phonetrack.android.jobedit

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.model.DBSession
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.SessionServerSyncHelper

/**
 * The job editor's state: the form, and the job as saved. Loading and saving run off the
 * main thread. A new job starts from [newJob] (the last values used, or a shared address).
 */
class JobEditorViewModel(
    app: Application,
    val kind: JobKind,
    private val jobId: Long,
    private val newJob: () -> DBLogjob,
    val sigMotionSupported: Boolean,
) : AndroidViewModel(app) {

    private val db = PhoneTrackSQLiteOpenHelper.getInstance(app)
    private val allowedHttp = AllowedHttpAddresses.get(app)

    /** Null until loaded. */
    var form by mutableStateOf<JobForm?>(null)
        private set

    /** The job as saved; null for a new one. */
    var saved by mutableStateOf<DBLogjob?>(null)
        private set

    var sessions by mutableStateOf<List<DBSession>>(emptyList())
        private set

    /** Whether "Select session" applies: sessions of the account's own (not shared ones). */
    var hasOwnSessions by mutableStateOf(false)
        private set

    val serverConfigured: Boolean = SessionServerSyncHelper.isConfigured(app)

    /** Set once, for a new PhoneTrack job: ask which session to log to. */
    var askForSession by mutableStateOf(false)

    init {
        viewModelScope.launch {
            val (job, list, own) = withContext(Dispatchers.IO) {
                val job = if (jobId > 0) db.getLogjob(jobId) else null
                Triple(job, db.sessions, db.sessionsNotShared.isNotEmpty())
            }
            saved = job
            sessions = list
            hasOwnSessions = own
            val start = JobForm.from(kind, job ?: newJob(), sigMotionSupported)
            form = start.copy(allowHttp = httpAllowed(start.url))
            // a new PhoneTrack job: fill it from the only session, or ask which one
            if (kind == JobKind.PHONETRACK && job == null && start.title.isEmpty() && list.isNotEmpty()) {
                if (list.size == 1) useSession(list[0]) else askForSession = true
            }
        }
    }

    fun update(change: (JobForm) -> JobForm) {
        form = form?.let(change)
    }

    /** A new address also brings back the HTTP choice saved for it. */
    fun setUrl(url: String) = update { it.copy(url = url, allowHttp = httpAllowed(url)) }

    fun useSession(session: DBSession) {
        val title = getApplication<Application>().getString(R.string.logjob_title_log_to, session.name)
        update { it.copy(title = title, url = session.nextURL.orEmpty(), token = session.token.orEmpty()) }
        form?.let { setUrl(it.url) }
    }

    /** Fills the fields from a PhoneTrack logging address; false if it isn't one. */
    fun importLoggingUrl(url: String): Boolean {
        val parsed = PhoneTrackLoggingUrl.parse(url) ?: return false
        update { it.copy(title = "From PhoneTrack logging URL", deviceName = parsed.deviceName, token = parsed.token) }
        setUrl(parsed.serverUrl)
        return true
    }

    private fun httpAllowed(url: String) = AllowedHttpAddresses.isHttp(url) && allowedHttp.isAllowed(url)

    /**
     * Saves the form (only if something changed) and remembers its logging values for the
     * next new job. Returns the job's id, for the logger to pick up the change; null if
     * nothing was written.
     */
    suspend fun save(): Long? = withContext(Dispatchers.IO) {
        val form = form ?: return@withContext null
        if (form.hasUrl && AllowedHttpAddresses.isHttp(form.url)) allowedHttp.set(form.url, form.allowHttp)
        val values = form.saved()
        val job = saved
        val id = if (job != null) {
            if (!form.differsFrom(job)) {
                null
            } else {
                db.updateLogjobAndSync(
                    job, values.title, values.token, values.url, values.deviceName, values.post,
                    values.minTime, values.minDistance, values.minAccuracy, values.keepGpsOn,
                    values.sigMotion, values.sigMotionMixed, values.timeout,
                    values.login, values.password, values.json, values.skipPlaces,
                ).id
            }
        } else {
            db.addLogjob(values.toLogjob())
        }
        rememberLastValues(values)
        id
    }

    suspend fun delete() = withContext(Dispatchers.IO) {
        saved?.let { db.deleteLogjob(it.id) }
    }

    private fun rememberLastValues(v: JobForm.Saved) {
        PreferenceManager.getDefaultSharedPreferences(getApplication()).edit {
            putInt(LAST_MINTIME, v.minTime)
            putInt(LAST_MINDISTANCE, v.minDistance)
            putInt(LAST_MINACCURACY, v.minAccuracy)
            putBoolean(LAST_KEEPGPSON, v.keepGpsOn)
            putBoolean(LAST_SIGMOTION, v.sigMotion)
            putBoolean(LAST_SIGMOTION_MIXED, v.sigMotionMixed)
            putInt(LAST_TIMEOUT, v.timeout)
        }
    }

    companion object {
        // the last logging values used, as the new-job defaults (keys unchanged from the old editor)
        const val LAST_MINTIME = "settingsLastMintime"
        const val LAST_MINDISTANCE = "settingsLastMindist"
        const val LAST_MINACCURACY = "settingsLastMinacc"
        const val LAST_KEEPGPSON = "settingsLastKeepGpsOn"
        const val LAST_SIGMOTION = "settingsLastSigMotion"
        const val LAST_SIGMOTION_MIXED = "settingsLastSigMotionMixed"
        const val LAST_TIMEOUT = "settingsLastTimeout"
    }
}
