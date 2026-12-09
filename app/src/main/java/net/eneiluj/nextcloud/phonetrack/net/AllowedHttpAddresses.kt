package net.eneiluj.nextcloud.phonetrack.net

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.IOException
import java.net.URL

/**
 * Connections are HTTPS only. Plain HTTP is allowed only to an address (host and port) the
 * user explicitly marked as unencrypted, after a warning: typically a server on the home
 * network without TLS. An https:// to http:// redirect is never followed (WebTrackHelper).
 *
 * Android's own cleartext block (network_security_config.xml) is fixed at build time and
 * can't follow a setting, so it stays off and this is checked for every connection by the
 * shared client ([Http]).
 */
class AllowedHttpAddresses(private val prefs: SharedPreferences) {

    fun isAllowed(url: URL): Boolean =
        !url.protocol.equals("http", ignoreCase = true) || key(url) in addresses()

    fun isAllowed(url: String): Boolean = try {
        isAllowed(URL(url))
    } catch (e: Exception) {
        false
    }

    fun set(url: String, allowed: Boolean) {
        val key = try {
            key(URL(url))
        } catch (e: Exception) {
            return
        }
        val updated = addresses().toMutableSet().apply { if (allowed) add(key) else remove(key) }
        prefs.edit(commit = true) { putStringSet(KEY, updated) }
    }

    fun addresses(): Set<String> = prefs.getStringSet(KEY, emptySet()) ?: emptySet()

    /** Stops allowing an address as listed by [addresses] ("host:port"). */
    fun remove(address: String) {
        prefs.edit(commit = true) { putStringSet(KEY, addresses() - address) }
    }

    /** Throws if [url] is plain HTTP to an address that isn't allowed. */
    @Throws(CleartextNotAllowedException::class)
    fun check(url: URL) {
        if (!isAllowed(url)) throw CleartextNotAllowedException(url.host)
    }

    companion object {
        const val PREFS_NAME = "allowed_http"
        private const val KEY = "addresses"

        @Volatile
        private var shared: AllowedHttpAddresses? = null

        @JvmStatic
        fun get(context: Context): AllowedHttpAddresses =
            shared ?: synchronized(this) {
                shared ?: AllowedHttpAddresses(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { shared = it }
            }

        /** Set up at app start, so code without a Context can check (see SupportUtil). */
        @JvmStatic
        fun shared(): AllowedHttpAddresses? = shared

        @JvmStatic
        fun isHttp(url: String?): Boolean = url?.trim()?.startsWith("http://", ignoreCase = true) == true

        /** The address ("host:port", as listed by [addresses]) of an http:// [url], or null. */
        @JvmStatic
        fun addressOf(url: String?): String? = try {
            url?.takeIf { isHttp(it) }?.let { key(URL(it.trim())) }
        } catch (e: Exception) {
            null
        }

        private fun key(url: URL): String {
            val port = if (url.port == -1) url.defaultPort else url.port
            return TrustedCertificates.normalizeHost(url.host) + ":" + port
        }
    }
}

/** Plain HTTP to an address the user hasn't allowed. Sending stays paused until they decide. */
class CleartextNotAllowedException(val host: String) :
    IOException("Unencrypted HTTP to $host isn't allowed. Use https://, or allow HTTP for this address.") {

    companion object {
        @JvmStatic
        fun find(error: Throwable?): CleartextNotAllowedException? {
            var e = error
            val seen = HashSet<Throwable>()
            while (e != null && seen.add(e)) {
                if (e is CleartextNotAllowedException) return e
                e = e.cause
            }
            return null
        }
    }
}
