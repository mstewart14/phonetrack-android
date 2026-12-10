package net.eneiluj.nextcloud.phonetrack.android.joblist

import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import java.net.URL

/** The drawer's choices of which jobs to list. */
enum class JobFilter(val label: Int, val icon: Int) {
    ALL(R.string.label_all_logjobs, R.drawable.ic_allgrey_24dp),
    ENABLED(R.string.label_enabled, R.drawable.ic_check_box_grey_24dp),
    PHONETRACK(R.string.label_phonetrack_lj, R.drawable.ic_phonetrack_grey_24dp),
    CUSTOM(R.string.label_custom_lj, R.drawable.ic_link_menu_grey_24dp),
    ;

    fun matches(job: DBLogjob): Boolean = when (this) {
        ALL -> true
        ENABLED -> job.isEnabled
        PHONETRACK -> isPhoneTrackSession(job)
        CUSTOM -> !isPhoneTrackSession(job)
    }

    companion object {
        /** Has a session token and device name (the PhoneTrack list); the rest are custom or Maps jobs. */
        fun isPhoneTrackSession(job: DBLogjob) = job.token.isNotEmpty() && job.deviceName.isNotEmpty()
    }
}

fun kindOf(job: DBLogjob): JobKind = when {
    job.token.isEmpty() && job.deviceName.isEmpty() && job.url.isEmpty() -> JobKind.MAPS
    job.token.isEmpty() && job.deviceName.isEmpty() -> JobKind.CUSTOM
    else -> JobKind.PHONETRACK
}

/** One job as the list shows it. */
data class JobRow(
    val id: Long,
    val title: String,
    /** Device name and address, or just the address. */
    val subtitle: String,
    val kind: JobKind,
    val enabled: Boolean,
    /** Enabled and a position found since it was switched on. */
    val located: Boolean,
    /** Positions not sent yet. */
    val pending: Int,
    /** Positions sent this run. */
    val sent: Int,
    /** A PhoneTrack job, which the map can show. */
    val onMap: Boolean,
)

fun subtitleOf(job: DBLogjob): String =
    if (job.deviceName.isNotEmpty()) "${job.deviceName} => ${job.url}" else job.url

/** How many jobs each filter lists. */
data class JobCounts(val all: Int = 0, val enabled: Int = 0, val phonetrack: Int = 0, val custom: Int = 0) {
    fun of(filter: JobFilter) = when (filter) {
        JobFilter.ALL -> all
        JobFilter.ENABLED -> enabled
        JobFilter.PHONETRACK -> phonetrack
        JobFilter.CUSTOM -> custom
    }

    companion object {
        fun of(jobs: List<DBLogjob>) = JobCounts(
            all = jobs.size,
            enabled = jobs.count { it.isEnabled },
            phonetrack = jobs.count { JobFilter.isPhoneTrackSession(it) },
            custom = jobs.count { !JobFilter.isPhoneTrackSession(it) },
        )
    }
}

/**
 * What deleting jobs leaves unused: certificates trusted for their hosts and plain HTTP
 * allowed to their addresses, when no remaining job and not the account uses them.
 */
data class Forgettable(val certificateHosts: List<String>, val httpAddresses: List<String>) {
    val isEmpty get() = certificateHosts.isEmpty() && httpAddresses.isEmpty()
}

/** Finds and forgets trust left unused by deleted jobs, and can put it back (undo). */
class TrustCleanup(private val certificates: TrustedCertificates, private val http: AllowedHttpAddresses) {

    /** What [forget] took away, to put back. */
    class Forgotten(val pins: List<TrustedCertificates.Pin>, val httpAddresses: List<String>)

    /** [stillUsed]: the addresses of the remaining jobs and of the account. */
    fun forgettable(deleted: List<String>, stillUsed: List<String>): Forgettable {
        val usedHosts = stillUsed.mapNotNull(::hostOf).toSet()
        val usedHttp = stillUsed.mapNotNull { AllowedHttpAddresses.addressOf(it) }.toSet()
        val allowedHttp = http.addresses()
        val hosts = deleted.mapNotNull(::hostOf).distinct()
            .filter { it !in usedHosts && certificates.get(it) != null }
        val addresses = deleted.mapNotNull { AllowedHttpAddresses.addressOf(it) }.distinct()
            .filter { it !in usedHttp && it in allowedHttp }
        return Forgettable(hosts, addresses)
    }

    fun forget(what: Forgettable): Forgotten {
        val pins = what.certificateHosts.mapNotNull { certificates.get(it) }
        what.certificateHosts.forEach(certificates::remove)
        what.httpAddresses.forEach(http::remove)
        return Forgotten(pins, what.httpAddresses)
    }

    fun restore(forgotten: Forgotten) {
        forgotten.pins.forEach { certificates.trust(it.host, it.certificate, it.acceptedAt) }
        forgotten.httpAddresses.forEach { http.set("http://$it/", true) }
    }

    companion object {
        fun hostOf(url: String): String? = try {
            URL(url.trim()).host.takeIf { it.isNotEmpty() }?.let(TrustedCertificates::normalizeHost)
        } catch (e: Exception) {
            null
        }
    }
}
