package net.eneiluj.nextcloud.phonetrack.android.settings

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import java.util.Date

/**
 * Settings → Manage certificates, in two sections: the certificates the user trusted (one
 * row per host: fingerprint and date) and the addresses allowed to use unencrypted HTTP.
 * Tapping a row shows the details and lets the user remove it.
 */
@Composable
fun CertificatesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    // a certificate may be trusted elsewhere (login, job editor, notification) meanwhile
    var reload by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        reload++
        onPauseOrDispose {}
    }
    val pins = remember(reload) { TrustedCertificates.get(context).all() }
    val addresses = remember(reload) { AllowedHttpAddresses.get(context).addresses().sorted() }
    val dateFormat = remember(context) { DateFormat.getMediumDateFormat(context) }

    var shownPin by remember { mutableStateOf<TrustedCertificates.Pin?>(null) }
    var shownAddress by remember { mutableStateOf<String?>(null) }

    PhoneTrackScaffold(title = stringResource(R.string.settings_cert_category), onBack = onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            Category(R.string.trusted_certs_section)
            if (pins.isEmpty()) Note(R.string.trusted_certs_empty)
            for (pin in pins) {
                ActionRow(null, pin.host, stringResource(R.string.trusted_certs_row, pin.sha256.take(23), dateFormat.format(Date(pin.acceptedAt)))) {
                    shownPin = pin
                }
            }
            Category(R.string.http_allowed_section)
            if (addresses.isEmpty()) Note(R.string.http_allowed_empty)
            for (address in addresses) {
                ActionRow(null, address, stringResource(R.string.http_allowed_row)) { shownAddress = address }
            }
        }
    }

    shownPin?.let { pin ->
        val cert = pin.certificate
        DetailsDialog(
            title = pin.host,
            text = stringResource(
                R.string.cert_details,
                cert.subjectX500Principal.name,
                cert.issuerX500Principal.name,
                dateFormat.format(cert.notBefore),
                dateFormat.format(cert.notAfter),
                pin.sha256,
            ),
            remove = stringResource(R.string.trusted_certs_remove),
            onDismiss = { shownPin = null },
        ) {
            TrustedCertificates.get(context).remove(pin.host)
            Toast.makeText(context, resources.getString(R.string.trusted_certs_removed, pin.host), Toast.LENGTH_LONG).show()
            shownPin = null
            reload++
        }
    }
    shownAddress?.let { address ->
        DetailsDialog(
            title = address,
            text = stringResource(R.string.http_allowed_details, address),
            remove = stringResource(R.string.http_allowed_remove),
            onDismiss = { shownAddress = null },
        ) {
            AllowedHttpAddresses.get(context).remove(address)
            Toast.makeText(context, resources.getString(R.string.http_allowed_removed, address), Toast.LENGTH_LONG).show()
            shownAddress = null
            reload++
        }
    }
}

@Composable
private fun Note(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 72.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
    )
}

@Composable
private fun DetailsDialog(title: String, text: String, remove: String, onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(text) } },
        confirmButton = { TextButton(onClick = onRemove) { Text(remove) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.trusted_certs_close)) } },
    )
}
