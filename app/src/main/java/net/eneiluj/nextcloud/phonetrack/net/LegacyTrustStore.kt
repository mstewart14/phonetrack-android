package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * One-time move of the certificates accepted in cert4android, which PhoneTrack used before,
 * into [TrustedCertificates], so nobody has to accept their server again.
 *
 * cert4android kept them in app_KeyStore/KeyStore.bks, one entry per accepted certificate
 * with the alias "host|SHA-256 fingerprint" (since the per-host fix, C3 in the security
 * review). Older entries without a host aren't tied to a server and are dropped.
 */
object LegacyTrustStore {
    private const val TAG = "LegacyTrustStore"

    @JvmStatic
    fun migrate(context: Context) {
        val dir = File(context.dataDir, "app_KeyStore")
        val file = File(dir, "KeyStore.bks")
        if (!file.exists()) return
        try {
            val keyStore = KeyStore.getInstance("BKS")
            file.inputStream().use { keyStore.load(it, null) }
            val moved = importFrom(keyStore, TrustedCertificates.get(context))
            Log.i(TAG, "Moved $moved certificate(s) from the old trust store")
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the old trust store; its certificates will be asked about again", e)
        }
        file.delete()
        dir.delete()
    }

    /** Imports host-bound entries; when a host has several, keeps the most recently issued. */
    @JvmStatic
    fun importFrom(keyStore: KeyStore, pins: TrustedCertificates): Int {
        val newest = HashMap<String, X509Certificate>()
        for (alias in keyStore.aliases()) {
            val host = alias.substringBefore('|', missingDelimiterValue = "")
            if (host.isEmpty()) continue
            val cert = keyStore.getCertificate(alias) as? X509Certificate ?: continue
            val key = TrustedCertificates.normalizeHost(host)
            val current = newest[key]
            if (current == null || cert.notBefore.after(current.notBefore)) newest[key] = cert
        }
        for ((host, cert) in newest) {
            if (pins.get(host) == null) pins.trust(host, cert)
        }
        return newest.size
    }
}
