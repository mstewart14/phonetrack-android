package net.eneiluj.nextcloud.phonetrack.android.activity

import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobEditorHost
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobEditorScreen
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobEditorViewModel
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.net.ConnectionTest
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.util.ICallback

/**
 * Edits a log job, or creates one when no [PARAM_LOGJOB_ID] is given. One subclass per kind
 * of job, so the manifest (and the share targets) stay as they were.
 */
abstract class EditLogjobActivity : AppCompatActivity(), JobEditorHost {

    protected abstract val kind: JobKind

    /** A new job's starting values; [defaults] holds the last logging values used. */
    protected abstract fun newJob(defaults: DBLogjob): DBLogjob

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val jobId = intent.getLongExtra(PARAM_LOGJOB_ID, 0)
        val sigMotion = (getSystemService(SENSOR_SERVICE) as SensorManager)
            .getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) != null
        val screenTitle = title?.toString().orEmpty()
        setContent {
            PhoneTrackTheme {
                val model: JobEditorViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { JobEditorViewModel(application, kind, jobId, { newJob(lastValues()) }, sigMotion) }
                    },
                )
                JobEditorScreen(model, screenTitle, this, onBack = ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // another job (or a shared address) while open: start over with it
        setIntent(intent)
        viewModelStore.clear()
        recreate()
    }

    private fun lastValues(): DBLogjob {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        return DBLogjob(
            0, "", "", "", "",
            prefs.getInt(JobEditorViewModel.LAST_MINTIME, 60),
            prefs.getInt(JobEditorViewModel.LAST_MINDISTANCE, 5),
            prefs.getInt(JobEditorViewModel.LAST_MINACCURACY, 50),
            prefs.getBoolean(JobEditorViewModel.LAST_KEEPGPSON, false),
            prefs.getBoolean(JobEditorViewModel.LAST_SIGMOTION, false),
            prefs.getBoolean(JobEditorViewModel.LAST_SIGMOTION_MIXED, false),
            prefs.getInt(JobEditorViewModel.LAST_TIMEOUT, 59),
            false, false, 0, null, null, false,
        )
    }

    /** The text another app shared to create a job from, if any. */
    protected fun sharedText(): String? =
        if (Intent.ACTION_SEND == intent.action && "text/plain" == intent.type) intent.getStringExtra(Intent.EXTRA_TEXT) else null

    override fun testConnection(url: String, allowHttp: Boolean) = ConnectionTest.run(this, url, allowHttp, null)

    override fun finished(changedId: Long?) {
        if (changedId != null) {
            startService(
                Intent(this, LoggerService::class.java)
                    .putExtra(LogjobsListViewActivity.UPDATED_LOGJOBS, true)
                    .putExtra(LogjobsListViewActivity.UPDATED_LOGJOB_ID, changedId),
            )
        }
        finish()
    }

    override fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun shareDevice(url: String, token: String, deviceName: String) {
        val syncHelper = PhoneTrackSQLiteOpenHelper.getInstance(this).phonetrackServerSyncHelper
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val accountUrl = if (prefs.getBoolean(SettingsActivity.SETTINGS_USE_SSO, false)) {
            prefs.getString(SettingsActivity.SETTINGS_SSO_URL, SettingsActivity.DEFAULT_SETTINGS)
        } else {
            prefs.getString(SettingsActivity.SETTINGS_URL, SettingsActivity.DEFAULT_SETTINGS)
        }.orEmpty().trimEnd('/')
        // the account can only share devices of sessions on its own server
        if (url.trimEnd('/') != accountUrl) {
            toast(getString(R.string.error_share_dev_same_url))
            return
        }
        val started = syncHelper.shareDevice(token, deviceName, object : ICallback {
            override fun onFinish() = Unit
            override fun onScheduled() = Unit
            override fun onFinish(publicUrl: String?, message: String?) {
                if (publicUrl == null) {
                    toast(getString(R.string.error_share_dev_helper, message))
                    return
                }
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_dev_title))
                    .putExtra(Intent.EXTRA_TEXT, publicUrl)
                startActivity(Intent.createChooser(send, getString(R.string.share_dev_title)))
            }
        })
        if (!started) toast(getString(R.string.error_share_dev_network))
    }

    companion object {
        const val PARAM_LOGJOB_ID = "logjobId"
    }
}

/** A job logging to a PhoneTrack session. */
class EditPhoneTrackLogjobActivity : EditLogjobActivity() {
    override val kind = JobKind.PHONETRACK

    override fun newJob(defaults: DBLogjob): DBLogjob = defaults.apply {
        setUrl(getString(R.string.default_nextcloud_url))
        setDeviceName(android.os.Build.MODEL.replace(" ", "").replace("/", ""))
        sharedText()?.let { if (!setAttrFromLoggingUrl(it)) toast(getString(R.string.error_invalid_pt_url)) }
    }.let { job ->
        // the token has no setter: rebuild with the placeholder unless the shared address set one
        if (job.token.isNullOrEmpty()) job.withToken(getString(R.string.default_session_token)) else job
    }
}

/** A job logging to any address. */
class EditCustomLogjobActivity : EditLogjobActivity() {
    override val kind = JobKind.CUSTOM

    override fun newJob(defaults: DBLogjob): DBLogjob = defaults.apply {
        setUrl("https://" + getString(R.string.example_hostname) + "/page?lat=%LAT&lon=%LON&timestamp=%TIMESTAMP")
        val shared = sharedText()
        if (shared != null) {
            if (shared.startsWith("http")) setUrl(shared) else toast(getString(R.string.error_invalid_url))
        }
    }
}

/** A job logging to Nextcloud Maps. */
class EditMapsLogjobActivity : EditLogjobActivity() {
    override val kind = JobKind.MAPS

    override fun newJob(defaults: DBLogjob): DBLogjob = defaults
}

private fun DBLogjob.withToken(token: String) = DBLogjob(
    id, title, url, token, deviceName, minTime, minDistance, minAccuracy, keepGpsOnBetweenFixes(),
    useSignificantMotion(), useSignificantMotionMixed(), locationRequestTimeout, post, isEnabled ?: false,
    nbSync, login, password, json,
)
