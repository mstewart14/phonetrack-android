package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Locale

/**
 * Certificates the user approved for servers the system doesn't trust (self-signed ones,
 * typically). Each certificate is pinned to one host name and is never accepted for another.
 * A host has at most one pinned certificate: approving a new one replaces the old one.
 *
 * Stored in its own preferences file. Pins are public certificates, not secrets, so they're
 * kept in backups: restoring them avoids being asked again on a new phone.
 */
class TrustedCertificates(private val prefs: SharedPreferences) {

    data class Pin(val host: String, val certificate: X509Certificate, val acceptedAt: Long) {
        val sha256: String get() = sha256(certificate)
    }

    @Synchronized
    fun get(host: String): Pin? {
        val key = normalizeHost(host)
        return prefs.getString(key, null)?.let { decode(key, it) }
    }

    @Synchronized
    fun all(): List<Pin> =
        prefs.all.mapNotNull { (key, value) -> (value as? String)?.let { decode(key, it) } }
            .sortedBy { it.host }

    /** Pins [certificate] for [host], replacing any certificate pinned for it before. */
    @Synchronized
    fun trust(host: String, certificate: X509Certificate, acceptedAt: Long = System.currentTimeMillis()) {
        // commit: the decision must be saved before the connection is tried again
        prefs.edit(commit = true) { putString(normalizeHost(host), encode(certificate, acceptedAt)) }
    }

    @Synchronized
    fun remove(host: String) {
        prefs.edit(commit = true) { remove(normalizeHost(host)) }
    }

    @Synchronized
    fun clear() {
        prefs.edit(commit = true) { clear() }
    }

    private fun encode(certificate: X509Certificate, acceptedAt: Long) =
        "$acceptedAt;" + Base64.getEncoder().encodeToString(certificate.encoded)

    private fun decode(host: String, value: String): Pin? = try {
        val (acceptedAt, der) = value.split(';', limit = 2)
        Pin(host, parseCertificate(Base64.getDecoder().decode(der)), acceptedAt.toLong())
    } catch (e: Exception) {
        null
    }

    companion object {
        /** Must match the file name in the backup rules if it's ever excluded. */
        const val PREFS_NAME = "trusted_certificates"

        @Volatile
        private var instance: TrustedCertificates? = null

        @JvmStatic
        fun get(context: Context): TrustedCertificates =
            instance ?: synchronized(this) {
                instance ?: TrustedCertificates(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }

        @JvmStatic
        fun normalizeHost(host: String): String = host.trim().trimEnd('.').lowercase(Locale.ROOT)

        /** SHA-256 fingerprint as upper-case hex pairs separated by colons, as browsers show it. */
        @JvmStatic
        fun sha256(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString(":") { "%02X".format(it) }

        @JvmStatic
        fun parseCertificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }
}
