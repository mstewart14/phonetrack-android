package net.eneiluj.nextcloud.phonetrack.net

import android.annotation.SuppressLint
import android.content.Context
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Trusts what the system trusts (the platform trust manager, which follows
 * network_security_config.xml), and otherwise only a certificate the user pinned for
 * exactly this host, while it's within its validity dates. Anything else fails with
 * [UntrustedCertificateException]. It never asks anyone: screens do that when they
 * catch the exception.
 */
@SuppressLint("CustomX509TrustManager")
class PinningTrustManager(
    private val system: X509TrustManager,
    private val pins: TrustedCertificates,
    private val now: () -> Date = { Date() },
) : X509ExtendedTrustManager() {

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException("Client certificates aren't checked here")

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) =
        checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) =
        checkClientTrusted(chain, authType)

    /** Without a host a pin can't be checked, so only system-trusted certificates pass. */
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) =
        system.checkServerTrusted(chain, authType)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        val host = (socket as? SSLSocket)?.handshakeSession?.peerHost
        check(chain, host) {
            if (system is X509ExtendedTrustManager) system.checkServerTrusted(chain, authType, socket)
            else system.checkServerTrusted(chain, authType)
        }
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        val host = engine?.handshakeSession?.peerHost ?: engine?.peerHost
        check(chain, host) {
            if (system is X509ExtendedTrustManager) system.checkServerTrusted(chain, authType, engine)
            else system.checkServerTrusted(chain, authType)
        }
    }

    private inline fun check(chain: Array<X509Certificate>, host: String?, systemCheck: () -> Unit) {
        val systemError = try {
            systemCheck()
            return
        } catch (e: CertificateException) {
            e
        }
        if (host.isNullOrEmpty() || chain.isEmpty()) throw systemError
        checkPinned(chain[0], host, systemError)
    }

    /** The decision for a certificate the system doesn't trust; also used by the login WebView. */
    @Throws(UntrustedCertificateException::class)
    fun checkPinned(leaf: X509Certificate, host: String, cause: Throwable? = null) {
        val pin = pins.get(host)
        try {
            leaf.checkValidity(now())
        } catch (e: CertificateException) {
            throw UntrustedCertificateException(host, leaf, UntrustedCertificateException.Reason.NOT_VALID_NOW, pin?.certificate, e)
        }
        when {
            pin == null ->
                throw UntrustedCertificateException(host, leaf, UntrustedCertificateException.Reason.UNKNOWN, null, cause)
            pin.certificate != leaf ->
                throw UntrustedCertificateException(host, leaf, UntrustedCertificateException.Reason.CHANGED, pin.certificate, cause)
        }
    }

    /** Whether [leaf] is the certificate pinned for [host] (and valid now). */
    fun isPinned(leaf: X509Certificate, host: String): Boolean = try {
        checkPinned(leaf, host)
        true
    } catch (e: UntrustedCertificateException) {
        false
    }

    /**
     * Host name check: the normal one, or else the certificate is the one pinned for this
     * host. Self-signed certificates often don't name the host they're used on (an IP
     * address, a LAN name); the pin ties them to it instead.
     */
    fun hostnameVerifier(default: HostnameVerifier): HostnameVerifier = HostnameVerifier { host, session ->
        default.verify(host, session) || pinnedFor(host, session)
    }

    private fun pinnedFor(host: String, session: SSLSession): Boolean {
        val leaf = try {
            session.peerCertificates.firstOrNull() as? X509Certificate
        } catch (e: Exception) {
            null
        } ?: return false
        return isPinned(leaf, host)
    }

    fun socketFactory(): SSLSocketFactory =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@PinningTrustManager), null) }.socketFactory

    /** Sets up an HTTPS connection to use this trust manager and host name check. */
    fun configure(connection: HttpsURLConnection) {
        connection.sslSocketFactory = socketFactory()
        connection.hostnameVerifier = hostnameVerifier(connection.hostnameVerifier)
    }

    companion object {
        @Volatile
        private var shared: PinningTrustManager? = null

        /** The app's trust manager: system CAs plus the user's pins. */
        @JvmStatic
        fun get(context: Context): PinningTrustManager =
            shared ?: synchronized(this) {
                shared ?: PinningTrustManager(systemTrustManager(), TrustedCertificates.get(context)).also { shared = it }
            }

        /** The platform's default trust manager (system CAs, following network_security_config.xml). */
        @JvmStatic
        fun systemTrustManager(keyStore: KeyStore? = null): X509TrustManager =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                .apply { init(keyStore) }
                .trustManagers.filterIsInstance<X509TrustManager>().first()
    }
}
