package net.eneiluj.nextcloud.phonetrack.net

import java.security.cert.CertificateException
import java.security.cert.X509Certificate

/**
 * A server presented a certificate that neither the system nor the user's pins trust.
 * Screens catch it (see [find]) to show the certificate and ask; background work
 * stops and tells the user instead.
 */
class UntrustedCertificateException(
    val host: String,
    val certificate: X509Certificate,
    val reason: Reason,
    /** The certificate pinned for [host] before, when [reason] is [Reason.CHANGED]. */
    val pinned: X509Certificate? = null,
    cause: Throwable? = null,
) : CertificateException(message(host, reason), cause) {

    enum class Reason {
        /** Not trusted by the system and never approved for this host. */
        UNKNOWN,

        /** A different certificate than the one approved for this host. */
        CHANGED,

        /** Expired or not valid yet; never accepted, even if approved before. */
        NOT_VALID_NOW,
    }

    companion object {
        private fun message(host: String, reason: Reason) = when (reason) {
            Reason.UNKNOWN -> "Certificate for $host isn't trusted"
            Reason.CHANGED -> "Certificate for $host has changed"
            Reason.NOT_VALID_NOW -> "Certificate for $host is expired or not valid yet"
        }

        /** The TLS stack wraps trust failures in SSLHandshakeException and the like; dig it out. */
        @JvmStatic
        fun find(error: Throwable?): UntrustedCertificateException? {
            var e = error
            val seen = HashSet<Throwable>()
            while (e != null && seen.add(e)) {
                if (e is UntrustedCertificateException) return e
                e.suppressed.firstNotNullOfOrNull { find(it) }?.let { return it }
                e = e.cause
            }
            return null
        }
    }
}
