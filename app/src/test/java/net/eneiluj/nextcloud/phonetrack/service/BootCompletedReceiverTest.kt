package net.eneiluj.nextcloud.phonetrack.service

import android.app.Application
import android.content.Intent
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BootCompletedReceiverTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)

    @After
    fun resetAutostart() = prefs.edit(commit = true) { remove(app.getString(R.string.pref_key_autostart)) }

    private fun autostart(on: Boolean) = prefs.edit(commit = true) { putBoolean(app.getString(R.string.pref_key_autostart), on) }

    private fun receive(action: String): Intent? {
        BootCompletedReceiver().onReceive(app, Intent(action))
        return shadowOf(app).nextStartedService
    }

    @Test
    fun startsLoggingAfterBootAndAfterAnUpdate() {
        autostart(true)
        assertEquals(LoggerService::class.java.name, receive(Intent.ACTION_BOOT_COMPLETED)?.component?.className)
        assertEquals(LoggerService::class.java.name, receive(Intent.ACTION_MY_PACKAGE_REPLACED)?.component?.className)
    }

    @Test
    fun followsTheAutoStartSetting() {
        autostart(false)
        assertNull(receive(Intent.ACTION_BOOT_COMPLETED))
        assertNull(receive(Intent.ACTION_MY_PACKAGE_REPLACED))
    }

    @Test
    fun ignoresOtherBroadcasts() {
        autostart(true)
        assertNull(receive(Intent.ACTION_PACKAGE_REPLACED))
    }
}
