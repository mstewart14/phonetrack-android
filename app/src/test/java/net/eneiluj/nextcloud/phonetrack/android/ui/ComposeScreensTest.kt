package net.eneiluj.nextcloud.phonetrack.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.eneiluj.nextcloud.phonetrack.android.activity.AboutScreen
import net.eneiluj.nextcloud.phonetrack.android.activity.SmsAlarmScreen
import net.eneiluj.nextcloud.phonetrack.android.activity.SyslogScreen
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.colorScheme
import net.eneiluj.nextcloud.phonetrack.net.CertificatePrompt
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException
import net.eneiluj.nextcloud.phonetrack.net.UntrustedCertificateException.Reason
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComposeScreensTest {

    @get:Rule
    val compose = createComposeRule()

    @After
    fun loggerOff() {
        SystemLogger.enabled = false
    }

    @Test
    fun darkThemeLightensABlackChoiceAndTextContrasts() {
        assertEquals(Color(0xFF444444), colorScheme(Color.Black, dark = true).primary)
        assertEquals(Color.Black, colorScheme(Color.Black, dark = false).primary)
        assertEquals(Color.Black, colorScheme(Color.White, dark = false).onPrimary)
        assertEquals(Color.White, colorScheme(Color(0xFF0082C9), dark = false).onPrimary)
    }

    @Test
    fun theAlarmScreenHasAStopButton() {
        var stopped = false
        compose.setContent { PhoneTrackTheme { SmsAlarmScreen(onStop = { stopped = true }) } }
        compose.onNodeWithText("Alarm started by SMS").assertIsDisplayed()
        compose.onNodeWithText("Stop").performClick()
        assertTrue(stopped)
    }

    @Test
    fun unknownCertificateCanBeTrustedOrRefused() {
        var trusted = false
        var refused = false
        compose.setContent {
            PhoneTrackTheme {
                CertificatePrompt(problem(Reason.UNKNOWN), "details", onTrust = { trusted = true }, onRefuse = { refused = true })
            }
        }
        compose.onNodeWithText("Unknown certificate").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Trust").performClick()
        assertTrue(trusted)
        assertEquals(false, refused)
    }

    @Test
    fun expiredCertificateOnlyGetsOk() {
        var refused = false
        compose.setContent {
            PhoneTrackTheme {
                CertificatePrompt(problem(Reason.NOT_VALID_NOW), "details", onTrust = {}, onRefuse = { refused = true })
            }
        }
        compose.onNodeWithText("Trust").assertDoesNotExist()
        compose.onNodeWithText("OK").performClick()
        assertTrue(refused)
    }

    @Test
    fun aboutTabsSwitch() {
        compose.setContent { PhoneTrackTheme { AboutScreen(onBack = {}) } }
        compose.onNodeWithText("Version".uppercase()).assertIsDisplayed()
        compose.onNodeWithText("License").performClick()
        compose.onNodeWithText("View license").assertIsDisplayed()
    }

    @Test
    fun activityLogExplainsHowToTurnItOnThenTurnsOn() {
        SystemLogger.enabled = false
        compose.setContent { PhoneTrackTheme { SyslogScreen(onBack = {}) } }
        compose.onNodeWithText("Activity logs are off", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Enable activity logs").performClick()
        // the log is cleared on a background thread first; waitUntil doesn't run the
        // main looper that the view model then resumes on, so run it here
        repeat(50) {
            if (!SystemLogger.enabled) {
                Thread.sleep(100)
                ShadowLooper.idleMainLooper()
            }
        }
        assertTrue(SystemLogger.enabled)
    }

    private fun problem(reason: Reason) = UntrustedCertificateException(
        "example.org",
        HeldCertificate.Builder().commonName("example.org").build().certificate,
        reason,
    )
}
