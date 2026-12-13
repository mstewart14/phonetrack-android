package net.eneiluj.nextcloud.phonetrack.android.activity

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.map.MapHost
import net.eneiluj.nextcloud.phonetrack.android.map.MapImages
import net.eneiluj.nextcloud.phonetrack.android.map.MapScreen
import net.eneiluj.nextcloud.phonetrack.android.map.MapViewModel
import net.eneiluj.nextcloud.phonetrack.android.map.TrackMap
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.service.LoggerService
import net.eneiluj.nextcloud.phonetrack.util.MapUtils

/**
 * A session's devices on a map, refreshed from the server while it's shown; or, opened with
 * [PARAM_JOBID], one job's positions stored on this phone, which can widen to its session.
 */
class MapActivity : AppCompatActivity(), MapHost {

    private val model: MapViewModel by viewModels()
    private lateinit var map: TrackMap
    private var sessionId = 0L
    private var jobId = 0L

    private val importMap = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        // a new file becomes a layer: start over with it
        if (uri != null && MapUtils.importMapFile(this, uri)) recreate()
    }

    private val locationUpdates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == LoggerService.BROADCAST_LOCATION_UPDATED) model.localPointAdded()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        sessionId = intent.getLongExtra(PARAM_SESSIONID, 0)
        jobId = intent.getLongExtra(PARAM_JOBID, 0)
        if (sessionId == 0L && jobId == 0L) {
            notFound()
            return
        }
        model.open(sessionId, jobId, intent.getBooleanExtra(PARAM_WHOLE_SESSION, false))
        map = TrackMap(this, model.camera)
        if (savedInstanceState == null) {
            val context = applicationContext
            lifecycleScope.launch(Dispatchers.IO) { MapImages.trim(context) }
        }
        setContent {
            PhoneTrackTheme {
                MapScreen(model, this, map)
                if (model.state.missing) LaunchedEffect(Unit) { notFound() }
            }
        }
    }

    private fun notFound() {
        val message = if (jobId != 0L) R.string.job_not_found else R.string.session_not_found
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (!::map.isInitialized) return
        map.onResume()
        model.startPolling()
        ContextCompat.registerReceiver(
            this, locationUpdates, IntentFilter(LoggerService.BROADCAST_LOCATION_UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onPause() {
        super.onPause()
        if (!::map.isInitialized) return
        model.camera = map.camera()
        map.onPause()
        model.stopPolling()
        unregisterReceiver(locationUpdates)
    }

    override fun onDestroy() {
        if (::map.isInitialized) map.onDestroy()
        super.onDestroy()
    }

    override fun importMapFile() = importMap.launch("*/*")

    override fun deleteMapFile() = MapUtils.showDeleteMapFileDialog(this)

    override val pinToHomeScreen: (() -> Unit)?
        get() = if (ShortcutManagerCompat.isRequestPinShortcutSupported(this)) ::pinShortcut else null

    /** A launcher shortcut that opens the job list with this map on top, showing what it shows now. */
    private fun pinShortcut() {
        val name = model.state.title
        val whole = model.state.wholeSession
        val list = Intent(applicationContext, LogjobsListViewActivity::class.java).setAction(Intent.ACTION_VIEW)
        val map = Intent(applicationContext, MapActivity::class.java).setAction(Intent.ACTION_VIEW)
        val id = if (jobId != 0L) {
            map.putExtra(PARAM_JOBID, jobId).putExtra(PARAM_WHOLE_SESSION, whole)
            if (whole) "mapjob${jobId}session" else "mapjob$jobId"
        } else {
            map.putExtra(PARAM_SESSIONID, sessionId)
            "map$sessionId"
        }
        val shortcut = ShortcutInfoCompat.Builder(this, id)
            .setShortLabel(name)
            .setLongLabel(getString(R.string.homescreen_map_shortcut_long_title, name))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_map_grey_24dp))
            .setIntents(arrayOf(list, map))
            .build()
        ShortcutManagerCompat.requestPinShortcut(applicationContext, shortcut, null)
    }

    companion object {
        const val PARAM_SESSIONID = "net.eneiluj.nextcloud.phonetrack.mapSessionId"
        const val PARAM_JOBID = "net.eneiluj.nextcloud.phonetrack.mapJobId"
        const val PARAM_WHOLE_SESSION = "net.eneiluj.nextcloud.phonetrack.mapWholeSession"
    }
}
