package net.eneiluj.nextcloud.phonetrack.android.account

import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates

/**
 * What one login attempt allowed: plain HTTP to the server, and certificates trusted on the
 * way. If the login isn't completed nothing uses them, so [revoke] takes them back (a
 * certificate that replaced another gets the old one back). [keep] once the login is stored.
 */
class LoginGrants(private val certificates: TrustedCertificates, private val http: AllowedHttpAddresses) {

    private var httpUrl: String? = null

    /** Host → the pin it had before this attempt (null: none). */
    private val pinsBefore = linkedMapOf<String, TrustedCertificates.Pin?>()

    /** Allows plain HTTP to [url], remembering it if it wasn't allowed already. */
    fun allowHttp(url: String) {
        if (http.isAllowed(url)) return
        http.set(url, true)
        httpUrl = url
    }

    /** Call before asking whether to trust a certificate for [host]. */
    fun aboutToTrust(host: String) {
        val key = TrustedCertificates.normalizeHost(host)
        if (key !in pinsBefore) pinsBefore[key] = certificates.get(key)
    }

    /**
     * The login is stored with [storedUrl]. The server may hand back another address than the
     * one typed (https:// after a redirect, typically): HTTP stays allowed only if it's used.
     */
    fun keep(storedUrl: String) {
        val allowed = httpUrl
        if (allowed != null && AllowedHttpAddresses.addressOf(allowed) != AllowedHttpAddresses.addressOf(storedUrl)) {
            http.set(allowed, false)
        }
        forget()
    }

    private fun forget() {
        httpUrl = null
        pinsBefore.clear()
    }

    fun revoke() {
        httpUrl?.let { http.set(it, false) }
        for ((host, before) in pinsBefore) {
            val now = certificates.get(host)
            when {
                before == null -> if (now != null) certificates.remove(host)
                now?.sha256 != before.sha256 -> certificates.trust(host, before.certificate, before.acceptedAt)
            }
        }
        forget()
    }
}
