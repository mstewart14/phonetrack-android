package net.eneiluj.nextcloud.phonetrack.android.activity

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.preference.PreferenceManager
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.BarAction
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.CheckableMenuItem
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.OverflowMenu
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.persistence.PhoneTrackSQLiteOpenHelper
import net.eneiluj.nextcloud.phonetrack.persistence.room.SyslogEntity
import net.eneiluj.nextcloud.phonetrack.service.JumpLimits
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger

/** The Activity log: what the logger and sync have been doing, when turned on. */
class SyslogManagerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PhoneTrackTheme {
                SyslogScreen(onBack = ::finish)
            }
        }
    }
}

class SyslogViewModel(app: Application) : AndroidViewModel(app) {

    private val helper = PhoneTrackSQLiteOpenHelper.getInstance(app)

    val lines: StateFlow<List<SyslogEntity>> = helper.database.syslog().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _enabled = MutableStateFlow(SystemLogger.enabled)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Turning the log on starts it afresh; turning it off keeps what's there. */
    fun toggle() {
        val enable = !SystemLogger.enabled
        viewModelScope.launch {
            if (enable) withContext(Dispatchers.IO) { helper.clearSyslog() }
            SystemLogger.enabled = enable
            // remembered, so the log keeps going after the app or the phone restarts
            PreferenceManager.getDefaultSharedPreferences(getApplication())
                .edit { putBoolean(getApplication<Application>().getString(R.string.pref_key_syslog_enabled), enable) }
            _enabled.value = enable
        }
    }

    /** The settings, the log jobs (without secrets) and every log line, as saved or shared. */
    suspend fun exportText(): String = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val provider = when (prefs.getString(context.getString(R.string.pref_key_providers), "1")) {
            "1" -> "GPS"
            "2" -> "Network"
            "3" -> "GPS and Network"
            else -> "unknown"
        }
        buildString {
            append("Location provider: ").append(provider).append('\n')
            append("Respect power saving state: ")
                .append(prefs.getBoolean(context.getString(R.string.pref_key_power_saving_awareness), false)).append('\n')
            append("Respect airplane mode state: ")
                .append(prefs.getBoolean(context.getString(R.string.pref_key_offline_mode_awareness), false)).append('\n')
            append("Leave out impossible jumps: ").append(JumpLimits.limits(context) ?: "off").append('\n')
            append('\n')
            for (job in helper.logjobs) {
                append(job.toPrivateString()).append("\n\n")
            }
            append('\n')
            for (line in helper.database.syslog().between(Long.MIN_VALUE, Long.MAX_VALUE)) {
                append('[').append(formatTime(line.timestamp)).append("] ").append(line.message).append('\n')
            }
        }
    }

    /** Writes the export to [uri]; returns the message to show. */
    suspend fun save(uri: Uri): String = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        try {
            val text = exportText()
            context.contentResolver.openOutputStream(uri)?.use { it.writer().use { w -> w.write(text) } }
                ?: throw java.io.IOException("can't open $uri")
            context.getString(R.string.syslog_saved_success, displayName(uri))
        } catch (e: Exception) {
            Log.e(TAG, "saving the activity log failed", e)
            e.toString()
        }
    }

    /** Writes the export to a file other apps can be given; null if it can't be written. */
    suspend fun exportFile(): Uri? = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        try {
            // see res/xml/file_paths.xml
            val file = File(File(context.cacheDir, "logs").apply { mkdirs() }, "phonetrack-logs.txt")
            file.writeText(exportText())
            FileProvider.getUriForFile(context, context.packageName + ".files", file)
        } catch (e: IOException) {
            Log.e(TAG, "writing the activity log to share failed", e)
            null
        }
    }

    private fun displayName(uri: Uri): String =
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()

    companion object {
        private const val TAG = "SyslogViewModel"
        private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss (Z)", Locale.ROOT)

        /** [seconds] since the epoch, as the log shows it. */
        fun formatTime(seconds: Long): String = synchronized(format) { format.format(seconds * 1000) }
    }
}

@Composable
fun SyslogScreen(onBack: () -> Unit, model: SyslogViewModel = viewModel()) {
    val lines by model.lines.collectAsStateWithLifecycle()
    val enabled by model.enabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            scope.launch { Toast.makeText(context, model.save(uri), Toast.LENGTH_LONG).show() }
        }
    }
    val shareTitle = stringResource(R.string.settings_share_syslogs)

    PhoneTrackScaffold(
        title = stringResource(R.string.action_syslog),
        onBack = onBack,
        actions = {
            BarAction(R.drawable.ic_save_grey_24dp, stringResource(R.string.settings_save_syslogs)) {
                saveLauncher.launch("phonetrack logs.txt")
            }
            BarAction(R.drawable.ic_share_grey_24dp, shareTitle) {
                scope.launch {
                    val file = model.exportFile()
                    if (file == null) {
                        Toast.makeText(context, R.string.syslog_share_failed, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    // as a file: there's a limit to how much text an intent can hold
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "phonetrack logs")
                        .putExtra(Intent.EXTRA_STREAM, file)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri("", file)
                    context.startActivity(Intent.createChooser(send, shareTitle))
                }
            }
            OverflowMenu { close ->
                CheckableMenuItem(stringResource(R.string.settings_toggle_syslogs), enabled) {
                    close()
                    model.toggle()
                }
            }
        },
    ) { padding ->
        SyslogLines(lines, enabled, padding)
    }
}

@Composable
private fun SyslogLines(lines: List<SyslogEntity>, enabled: Boolean, padding: PaddingValues) {
    if (lines.isEmpty() && !enabled) {
        Box(Modifier.padding(padding).fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.syslog_off_hint), style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    val listState = rememberLazyListState()
    // like the old screen: follow the newest line
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    SelectionContainer {
        LazyColumn(state = listState, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            items(lines, key = { it.id }) { line -> SyslogLine(line) }
        }
    }
}

@Composable
private fun SyslogLine(line: SyslogEntity) {
    val text = remember(line) {
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append("[${SyslogViewModel.formatTime(line.timestamp)}]")
            }
            append(" ${line.message.orEmpty()}")
        }
    }
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        // wrapped lines of one entry sit close together; entries are set apart by the padding
        lineHeight = 1.2.em,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
