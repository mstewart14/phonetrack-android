package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun nothingWithoutThePermission() {
        shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)
        assertFalse(Sms.send(app, "+16045550101", "short"))
    }
}
