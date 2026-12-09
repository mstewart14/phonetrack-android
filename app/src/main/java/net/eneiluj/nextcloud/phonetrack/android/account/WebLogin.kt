package net.eneiluj.nextcloud.phonetrack.android.account

import android.annotation.SuppressLint
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Build
import android.util.Log
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.net.CertificateDialog
import net.eneiluj.nextcloud.phonetrack.net.PinningTrustManager
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException
import java.io.ByteArrayInputStream
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale

private const val LOGIN_DATA_PREFIX = "nc://login/"

/**
 * The server's own login page (Nextcloud login flow, `index.php/login/flow`). When the user
 * has logged in and granted access, the page hands back an `nc://login/` link with the
 * server address, user name and an app password: [onLoginData] gets it.
 * [beforeTrustQuestion] is told the host before the user is asked to trust a certificate.
 */
@Composable
fun WebLoginScreen(
    activity: ComponentActivity,
    baseUrl: String,
    onBack: () -> Unit,
    beforeTrustQuestion: (String) -> Unit,
    onLoginData: (String) -> Unit,
) {
    var loading by remember { mutableStateOf(true) }
    PhoneTrackScaffold(title = stringResource(R.string.settings_server_settings), onBack = onBack) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        configure()
                        webViewClient = LoginClient(activity, baseUrl.toUri().host, beforeTrustQuestion, onLoginData) { loading = false }
                        loadUrl(baseUrl + "index.php/login/flow", mapOf("OCS-APIREQUEST" to "true"))
                    }
                },
                onRelease = {
                    // forget certificates proceeded with here: only the pins decide next time
                    it.clearSslPreferences()
                    it.destroy()
                },
            )
            if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configure() {
    settings.apply {
        allowFileAccess = false
        javaScriptEnabled = true // the login page needs it
        domStorageEnabled = true
        // the server lists the app password under this name
        userAgentString = Build.MANUFACTURER.take(1).uppercase(Locale.getDefault()) +
            Build.MANUFACTURER.drop(1).lowercase(Locale.getDefault()) + " " + Build.MODEL
        @Suppress("DEPRECATION")
        saveFormData = false
    }
}

private class LoginClient(
    private val activity: ComponentActivity,
    private val expectedHost: String?,
    private val beforeTrustQuestion: (String) -> Unit,
    private val onLoginData: (String) -> Unit,
    private val loaded: () -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (url.startsWith(LOGIN_DATA_PREFIX)) {
            onLoginData(url)
            return true
        }
        return false
    }

    override fun onPageFinished(view: WebView, url: String) {
        super.onPageFinished(view, url)
        loaded()
    }

    /**
     * Only an untrusted (e.g. self-signed) certificate on the server being logged into can be
     * accepted, if it's pinned for that host or the user trusts it now. A wrong host name, or
     * an expired or not yet valid certificate, is always refused.
     */
    @SuppressLint("WebViewClientOnReceivedSslError")
    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        val errorHost = error.url.toUri().host
        if (error.primaryError != SslError.SSL_UNTRUSTED || expectedHost == null || !expectedHost.equals(errorHost, ignoreCase = true)) {
            Log.w("PhoneTrack", "Refusing certificate error ${error.primaryError} for $errorHost")
            handler.cancel()
            return
        }
        val cert = certificateOf(error)
        if (cert == null) {
            handler.cancel()
            return
        }
        try {
            PinningTrustManager.get(activity.applicationContext).checkPinned(cert, expectedHost, null)
            handler.proceed()
        } catch (untrusted: UntrustedCertificateException) {
            // not trusted for this host yet (or changed, or expired): show it and ask
            beforeTrustQuestion(expectedHost)
            CertificateDialog.show(activity, untrusted) { trusted -> if (trusted) handler.proceed() else handler.cancel() }
        }
    }

    private fun certificateOf(error: SslError): X509Certificate? {
        val bytes = SslCertificate.saveState(error.certificate).getByteArray("x509-certificate") ?: return null
        return try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        } catch (e: CertificateException) {
            null
        }
    }
}
