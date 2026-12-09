package net.eneiluj.nextcloud.phonetrack.android.account

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.android.activity.SettingsActivity
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private class FakeHost : AccountHost {
        val calls = mutableListOf<String>()
        override fun pickFilesAccount() { calls += "pick" }
        override fun stopUsingFilesAccount() { calls += "stop" }
        override fun connect(url: String) { calls += "connect $url" }
    }

    private val host = FakeHost()

    private fun show(useFilesAccount: Boolean = false, url: String = "") =
        compose.setContent { PhoneTrackTheme { AccountScreen(host, useFilesAccount, url, onBack = {}) } }

    @Test
    fun addressesAreCompletedAndChecked() {
        assertEquals("https://cloud.example.org/", loginUrl(" cloud.example.org "))
        assertEquals("http://cloud.example.org/", loginUrl("http://cloud.example.org"))
        assertTrue(isValidLoginUrl("cloud.example.org"))
        assertFalse(isValidLoginUrl(""))
        assertFalse(isValidLoginUrl("not an address"))
        assertEquals("https://cloud.example.org/", SettingsActivity.normalizeUrlSuffix("https://cloud.example.org/remote.php/webdav"))
        assertEquals("https://cloud.example.org/", SettingsActivity.normalizeUrlSuffix("https://cloud.example.org"))
    }

    @Test
    fun connectsToTheCompletedAddress() {
        show()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithTag("url").performTextReplacement("cloud.example.org")
        compose.onNodeWithText("Connect").performClick()
        assertEquals(listOf("connect https://cloud.example.org/"), host.calls)
    }

    @Test
    fun httpNeedsTheWarningAccepted() {
        show()
        compose.onNodeWithTag("url").performTextReplacement("http://plain.example.org")
        compose.onNodeWithText("WARNING: \"http\" is unsafe. Please use \"https\".").assertExists()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        // cancelling the warning leaves the box unticked
        compose.onNodeWithText("Allow unencrypted connection (HTTP)").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Allow unencrypted connection (HTTP)").performClick()
        compose.onNodeWithText("Allow HTTP").performClick()
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals(listOf("connect http://plain.example.org/"), host.calls)
        // allowing it is the activity's job (so it can be taken back if the login isn't completed)
        assertFalse(AllowedHttpAddresses.get(context).isAllowed("http://plain.example.org/"))
    }

    @Test
    fun filesAccountHidesTheAddress() {
        show(useFilesAccount = true, url = "https://cloud.example.org/")
        compose.onNodeWithTag("url").assertDoesNotExist()
        compose.onNodeWithText("Use account from Nextcloud Files app").performClick()
        assertEquals(listOf("stop"), host.calls)
    }

    @Test
    fun switchingToTheFilesAccountOpensThePicker() {
        show()
        compose.onNodeWithText("Use account from Nextcloud Files app").performClick()
        assertEquals(listOf("pick"), host.calls)
    }
}
