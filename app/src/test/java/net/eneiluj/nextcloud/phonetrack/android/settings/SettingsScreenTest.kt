package net.eneiluj.nextcloud.phonetrack.android.settings

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.activity.SyslogViewModel
import net.eneiluj.nextcloud.phonetrack.android.map.MapImages
import net.eneiluj.nextcloud.phonetrack.android.map.MarkerDetail
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.net.AllowedHttpAddresses
import net.eneiluj.nextcloud.phonetrack.net.TrustedCertificates
import net.eneiluj.nextcloud.phonetrack.util.SystemLogger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private fun key(id: Int) = context.getString(id)

    private class FakeHost : SettingsHost {
        val calls = mutableListOf<String>()
        override fun openAccount() { calls += "account" }
        override fun openActivityLog() { calls += "log" }
        override fun importMapFile() { calls += "import" }
        override fun deleteMapFile() { calls += "delete" }
        override fun requestSmsPermissions() { calls += "sms" }
        override fun changeBatteryOptimization() { calls += "battery" }
        override fun providersChanged(value: String) { calls += "providers $value" }
        override fun themeChanged(dark: Boolean) { calls += "theme $dark" }
        override fun colorChanged() { calls += "color" }
        override fun freezeRulesChanged() { calls += "freeze" }
        override fun uploadRulesChanged() { calls += "upload" }
    }

    private val host = FakeHost()

    @Before
    fun clean() {
        prefs.edit().clear().commit()
        SettingsPrefs.storeDefaults(context)
    }

    @After
    fun loggerOff() {
        SystemLogger.enabled = false
    }

    private fun show() = compose.setContent { PhoneTrackTheme { SettingsScreen(host, onBack = {}, onOpenCertificates = {}) } }

    @Test
    fun groupSyncAndKeywordValidation() {
        assertTrue(isValidGroupSync("0"))
        assertTrue(isValidGroupSync("999999"))
        for (bad in listOf("", "1000000", "-1", "1.5", "abc")) assertFalse(bad, isValidGroupSync(bad))
        assertTrue(isValidSmsKeyword("phonetrack"))
        assertFalse(isValidSmsKeyword("  "))
    }

    @Test
    fun serverColourIsOnByDefaultAndHidesTheColourRow() {
        assertTrue(prefs.getBoolean(key(R.string.pref_key_use_server_color), false))
        show()
        compose.onNodeWithText("App main color").assertDoesNotExist()
        compose.onNodeWithText("Use server color").performScrollTo().performClick()
        assertFalse(prefs.getBoolean(key(R.string.pref_key_use_server_color), true))
        compose.onNodeWithText("App main color").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun markerDetailsAreChosenOneByOne() {
        fun shown() = MarkerDetail.parse(prefs.getString(key(R.string.pref_key_marker_details), null) ?: MarkerDetail.DEFAULT)
        fun tap(name: String) = compose
            .onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .performScrollTo().performClick()
        show()
        compose.onNodeWithText("Details on the map").performScrollTo().performClick()
        assertEquals(listOf(MarkerDetail.TIME, MarkerDetail.COORDINATES, MarkerDetail.ALTITUDE), shown())
        tap("Altitude")
        tap("Battery level")
        assertEquals(listOf(MarkerDetail.TIME, MarkerDetail.COORDINATES, MarkerDetail.BATTERY), shown())
        shown().forEach { tap(key(it.label)) }
        assertEquals(emptyList<MarkerDetail>(), shown())
        compose.onNodeWithText("Ok").performClick()
        compose.onNodeWithText("Only the device's name").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun choosingProvidersStoresAndTellsTheLogger() {
        show()
        compose.onNodeWithText("Location providers").performClick()
        compose.onNode(hasText("Network") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performClick()
        assertEquals("2", prefs.getString(key(R.string.pref_key_providers), null))
        assertEquals(listOf("providers 2"), host.calls)
        compose.onNode(hasText("Location providers") and hasText("Network")).assertIsDisplayed() // now the row's summary
    }

    @Test
    fun groupSyncRefusesBadNumbers() {
        show()
        compose.onNodeWithText("Send points by bunch of at least").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("1234567")
        compose.onNodeWithText("Ok").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("010")
        compose.onNodeWithText("Ok").performClick()
        assertEquals("10", prefs.getString(key(R.string.pref_key_group_sync), null))
    }

    @Test
    fun jumpLimitsCanBeChangedOrTurnedOff() {
        show()
        compose.onNode(hasText("Highest acceleration") and hasText("4 m/s²")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Highest speed") and hasText("252 km/h")).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("5")
        compose.onNodeWithText("Ok").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("0900")
        compose.onNodeWithText("Ok").performClick()
        assertEquals("900", prefs.getString(key(R.string.pref_key_jump_max_speed), null))
        val row = hasText("Highest speed") and hasText("900 km/h")
        compose.onNode(row).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Leave out impossible jumps").performScrollTo().performClick()
        assertFalse(prefs.getBoolean(key(R.string.pref_key_jump_filter), true))
        compose.onNode(row).assertIsNotEnabled()
    }

    @Test
    fun maxWaitIsGreyedOutUnlessSendingByBunch() {
        show()
        val row = hasText("Wait for a bunch at most") and hasText("15 minutes")
        compose.onNode(row).performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        prefs.edit().putString(key(R.string.pref_key_group_sync), "1").commit()
        compose.onNode(row).assertIsNotEnabled()
        prefs.edit().putString(key(R.string.pref_key_group_sync), "10").commit()
        compose.onNode(row).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("60")
        compose.onNodeWithText("Ok").performClick()
        assertEquals("60", prefs.getString(key(R.string.pref_key_group_sync_max_wait), null))
        assertEquals(listOf("upload"), host.calls)
        compose.onNodeWithText("60 minutes").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("0")
        compose.onNodeWithText("Ok").performClick()
        compose.onNodeWithText("No limit").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun smsKeywordShowsOnlyWhenListening() {
        show()
        compose.onNodeWithText("SMS keyword").assertDoesNotExist()
        compose.onNodeWithText("Listen to SMS").performScrollTo().performClick()
        assertTrue(prefs.getBoolean(key(R.string.pref_key_sms), false))
        assertEquals(listOf("sms"), host.calls)
        compose.onNodeWithText("SMS keyword").performScrollTo().assertIsDisplayed()
        // a refused permission turns it off again, and the screen follows
        prefs.edit().putBoolean(key(R.string.pref_key_sms), false).commit()
        compose.onNodeWithText("SMS keyword").assertDoesNotExist()
    }

    @Test
    fun alarmStopButtonIsOnUntilTurnedOff() {
        show()
        compose.onNodeWithText("Stop button for the alarm").assertDoesNotExist()
        prefs.edit().putBoolean(key(R.string.pref_key_sms), true).commit()
        compose.onNodeWithText("Stop button for the alarm").performScrollTo().assertIsOn().performClick()
        assertFalse(prefs.getBoolean(key(R.string.pref_key_sms_alarm_stop), true))
        compose.onNodeWithText("Stop button for the alarm").assertIsOff()
    }

    @Test
    fun smsSendersAllowedNumbersAndHelp() {
        prefs.edit().putBoolean(key(R.string.pref_key_sms), true).commit()
        show()
        compose.onNodeWithText("My contacts and allowed numbers").performScrollTo().assertIsDisplayed()
        // Robolectric grants nothing by default: contacts mode says so
        compose.onNodeWithText("Contacts permission is off", substring = true).performScrollTo().performClick()
        assertEquals(listOf("sms"), host.calls)

        compose.onNodeWithText("Allowed numbers").performScrollTo().performClick()
        compose.onNodeWithTag("allowed-number").performTextReplacement("+1 604 555 0101")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithTag("allowed-number").performTextReplacement("604-555-0101")
        compose.onNodeWithText("Add").assertIsNotEnabled() // the same number
        compose.onNodeWithTag("pick-contact").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ok").performClick()
        assertEquals("+1 604 555 0101", prefs.getString(key(R.string.pref_key_sms_allowed_numbers), null))

        compose.onNodeWithText("Who can send commands").performScrollTo().performClick()
        compose.onNodeWithText("Allowed numbers only").performClick()
        assertEquals("allowed", prefs.getString(key(R.string.pref_key_sms_senders), null))
        compose.onNodeWithText("Contacts permission is off", substring = true).assertDoesNotExist()

        compose.onNodeWithText("Listen to SMS").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithTag("sms-help").assertTextContains("phonetrack alarm", substring = true)
        assertTrue("a long press doesn't toggle", prefs.getBoolean(key(R.string.pref_key_sms), false))
    }

    @Test
    fun positionsKeptPerJob() {
        show()
        compose.onNodeWithText("The newest 10,000", substring = true).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("50000")
        compose.onNodeWithText("Up to about 4.6", substring = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("1000001")
        compose.onNodeWithText("A number from 0 to 1,000,000").assertIsDisplayed()
        compose.onNodeWithText("Ok").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("050000")
        compose.onNodeWithText("Ok").performClick()
        assertEquals("50000", prefs.getString(key(R.string.pref_key_stored_positions), null))
        compose.onNodeWithText("The newest 50,000", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun mapImagesBeingClearedShowIt() {
        val stored = listOf(MapImages.Stored("a", "Layer A", 2_000_000), MapImages.Stored("b", "Layer B", 1_000_000))
        val cleared = mutableListOf<String>()
        compose.setContent {
            PhoneTrackTheme { ClearMapImagesDialog(stored, setOf("a"), onDismiss = {}) { cleared += it.source } }
        }
        compose.onNodeWithTag("clearing-a").assertIsDisplayed()
        compose.onNodeWithText("Clearing…").assertIsDisplayed()
        compose.onNodeWithTag("clear-a").assertDoesNotExist()
        compose.onNodeWithTag("clear-b").performClick()
        assertEquals(listOf("b"), cleared)
    }

    @Test
    fun spaceForMapImages() {
        show()
        compose.onNodeWithText("Up to 100 MB", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("No limit: never removed automatically").performScrollTo().performClick()
        assertEquals("0", prefs.getString(key(R.string.pref_key_map_images), null))
        compose.onNodeWithText("No limit: never removed automatically", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun batteryOptimizationRow() {
        show()
        compose.onNodeWithText("Battery optimization").performScrollTo().performClick()
        assertEquals(listOf("battery"), host.calls)
    }

    @Test
    fun freezeRulesTellTheLogger() {
        show()
        compose.onNodeWithText("Respect power saving mode state").performScrollTo().performClick()
        assertTrue(prefs.getBoolean(key(R.string.pref_key_power_saving_awareness), false))
        assertEquals(listOf("freeze"), host.calls)
    }

    @Test
    fun certificatesScreenShowsEmptySections() {
        // both lists are kept in memory, and other tests may have added to them
        TrustedCertificates.get(context).all().forEach { TrustedCertificates.get(context).remove(it.host) }
        AllowedHttpAddresses.get(context).addresses().toList().forEach { AllowedHttpAddresses.get(context).remove(it) }
        compose.setContent { PhoneTrackTheme { CertificatesScreen(onBack = {}) } }
        compose.onNodeWithText("Trusted certificates").assertIsDisplayed()
        compose.onNodeWithText("No addresses are allowed to use unencrypted HTTP.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun activityLogSwitchIsRemembered() {
        SystemLogger.enabled = false // the logger's state is shared by all tests
        val model = SyslogViewModel(ApplicationProvider.getApplicationContext<Application>())
        model.toggle()
        // turning it on clears the old log on a background thread first
        val until = System.currentTimeMillis() + 10_000
        while (!prefs.getBoolean(key(R.string.pref_key_syslog_enabled), false) && System.currentTimeMillis() < until) {
            Thread.sleep(20)
            ShadowLooper.idleMainLooper()
        }
        assertTrue(prefs.getBoolean(key(R.string.pref_key_syslog_enabled), false))
        assertTrue(SystemLogger.enabled)
    }
}
