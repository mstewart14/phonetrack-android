package net.eneiluj.nextcloud.phonetrack.android.account

import android.util.Patterns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.util.PhoneTrackClientUtil
import java.net.URL

/** What the account screen asks of its activity. */
interface AccountHost {
    /** Opens the Nextcloud Files app's account picker. */
    fun pickFilesAccount()
    /** Stops using the Files app's account. */
    fun stopUsingFilesAccount()
    /**
     * Starts the server's login page for [url] (complete, ending in "/"). For an http://
     * address the user has agreed to an unencrypted connection.
     */
    fun connect(url: String)
}

/** The address as it will be used: https:// added when no scheme is typed, ending in "/". */
fun loginUrl(typed: String): String = PhoneTrackClientUtil.formatURL(typed.trim())

fun isValidLoginUrl(typed: String): Boolean = typed.isNotBlank() && Patterns.WEB_URL.matcher(loginUrl(typed)).matches()

/**
 * Settings → Account: either the Nextcloud Files app's account, or a server address whose
 * login page (Nextcloud's login flow) opens next. An http:// address needs "allow
 * unencrypted connection" ticked first, with a warning.
 */
@Composable
fun AccountScreen(host: AccountHost, useFilesAccount: Boolean, savedUrl: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var typed by rememberSaveable { mutableStateOf(savedUrl) }
    val url = loginUrl(typed)
    val isHttp = AllowedHttpAddresses.isHttp(url)
    var allowHttp by rememberSaveable {
        mutableStateOf(savedUrl.isNotBlank() && AllowedHttpAddresses.isHttp(loginUrl(savedUrl)) &&
            AllowedHttpAddresses.get(context).isAllowed(loginUrl(savedUrl)))
    }
    var httpWarning by rememberSaveable { mutableStateOf(false) }
    val valid = isValidLoginUrl(typed)
    val canConnect = valid && (!isHttp || allowHttp)
    val connect = {
        if (canConnect) host.connect(url)
    }

    PhoneTrackScaffold(title = stringResource(R.string.settings_server_settings), onBack = onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = useFilesAccount, role = Role.Switch) {
                        if (it) host.pickFilesAccount() else host.stopUsingFilesAccount()
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.use_sso_toggle), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.width(16.dp))
                Switch(checked = useFilesAccount, onCheckedChange = null)
            }
            if (!useFilesAccount) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text(stringResource(R.string.settings_url)) },
                    singleLine = true,
                    trailingIcon = if (valid) {
                        { Icon(painterResource(R.drawable.ic_check_grey600_24dp), contentDescription = null) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { connect() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("url"),
                )
                if (isHttp) {
                    Text(
                        stringResource(R.string.settings_url_warn_http),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = allowHttp, role = Role.Checkbox) {
                                if (it) httpWarning = true else allowHttp = false
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = allowHttp, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.http_allow), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Button(onClick = connect, enabled = canConnect, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.settings_submit))
                }
            }
        }
    }

    if (httpWarning) {
        AlertDialog(
            onDismissRequest = { httpWarning = false },
            title = { Text(stringResource(R.string.http_allow_warning_title)) },
            text = { Text(stringResource(R.string.http_allow_warning, hostOf(url))) },
            confirmButton = {
                TextButton(onClick = {
                    httpWarning = false
                    allowHttp = true
                }) { Text(stringResource(R.string.http_allow_confirm)) }
            },
            dismissButton = { TextButton(onClick = { httpWarning = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

/** Shown while the login details from the server are checked. */
@Composable
fun ConnectingScreen(onBack: () -> Unit) {
    PhoneTrackScaffold(title = stringResource(R.string.settings_server_settings), onBack = onBack) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator()
                Text(stringResource(R.string.settings_submitting))
            }
        }
    }
}

private fun hostOf(url: String): String = try {
    URL(url).let { if (it.port == -1) it.host else "${it.host}:${it.port}" }
} catch (e: Exception) {
    url
}
