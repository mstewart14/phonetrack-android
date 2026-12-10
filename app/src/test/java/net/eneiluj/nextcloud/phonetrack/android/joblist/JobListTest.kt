package net.eneiluj.nextcloud.phonetrack.android.joblist

import androidx.compose.ui.graphics.Color
import net.eneiluj.nextcloud.phonetrack.android.jobedit.JobKind
import net.eneiluj.nextcloud.phonetrack.model.DBLogjob
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.FakeSharedPreferences
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobListTest {

    private fun job(url: String, token: String = "", device: String = "", enabled: Boolean = false) =
        DBLogjob(0, "Job", url, token, device, 60, 5, 50, false, false, false, 30, false, enabled, 0, null, null, false)

    private val phonetrack = job("https://cloud.home/", token = "abc", device = "phone", enabled = true)
    private val custom = job("https://track.example/log?lat=%LAT")
    private val maps = job("")

    @Test
    fun kindsFiltersAndCounts() {
        assertEquals(JobKind.PHONETRACK, kindOf(phonetrack))
        assertEquals(JobKind.CUSTOM, kindOf(custom))
        assertEquals(JobKind.MAPS, kindOf(maps))
        assertEquals("phone => https://cloud.home/", subtitleOf(phonetrack))
        assertEquals("", subtitleOf(maps))

        val jobs = listOf(phonetrack, custom, maps)
        assertEquals(listOf(phonetrack), jobs.filter(JobFilter.ENABLED::matches))
        assertEquals(listOf(phonetrack), jobs.filter(JobFilter.PHONETRACK::matches))
        assertEquals(listOf(custom, maps), jobs.filter(JobFilter.CUSTOM::matches))
        // the drawer's counts match what each filter lists
        val counts = JobCounts.of(jobs)
        JobFilter.entries.forEach { assertEquals(it.name, jobs.count(it::matches), counts.of(it)) }
    }

    @Test
    fun searchHighlightIsPlainText() {
        // regex characters are just text (they used to crash the search)
        val text = highlight("Walk (daily) [x]", "(DAILY)", Color.Red)
        assertEquals("Walk (daily) [x]", text.text)
        assertEquals(listOf(5 to 12), text.spanStyles.map { it.start to it.end })
        assertTrue(highlight("abab", "ab", Color.Red).spanStyles.size == 2)
        assertTrue(highlight("abc", "", Color.Red).spanStyles.isEmpty())
    }

    private val pins = TrustedCertificates(FakeSharedPreferences())
    private val http = AllowedHttpAddresses(FakeSharedPreferences())
    private val cleanup = TrustCleanup(pins, http)
    private val cert = HeldCertificate.Builder().commonName("nas").build().certificate

    @Test
    fun onlyTrustNothingElseUsesIsForgettable() {
        pins.trust("nas.home", cert)
        pins.trust("shared.home", cert)
        http.set("http://plain.home:8080/", true)
        val forgettable = cleanup.forgettable(
            deleted = listOf("https://NAS.home/log", "https://shared.home/a", "http://plain.home:8080/x", "https://other.home/", ""),
            stillUsed = listOf("https://shared.home/b", "https://cloud.home/"),
        )
        assertEquals(listOf("nas.home"), forgettable.certificateHosts)
        assertEquals(listOf("plain.home:8080"), forgettable.httpAddresses)
        // the account (or another job) on the same address keeps it
        assertTrue(cleanup.forgettable(listOf("http://plain.home:8080/x"), listOf("http://plain.home:8080/")).isEmpty)
    }

    @Test
    fun forgottenTrustCanBePutBack() {
        pins.trust("nas.home", cert, acceptedAt = 1000)
        http.set("http://plain.home:8080/", true)
        val forgotten = cleanup.forget(Forgettable(listOf("nas.home"), listOf("plain.home:8080")))
        assertNull(pins.get("nas.home"))
        assertFalse(http.isAllowed("http://plain.home:8080/"))

        cleanup.restore(forgotten)
        assertEquals(cert, pins.get("nas.home")?.certificate)
        assertEquals(1000L, pins.get("nas.home")?.acceptedAt)
        assertTrue(http.isAllowed("http://plain.home:8080/"))
    }
}
