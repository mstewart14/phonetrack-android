package net.eneiluj.nextcloud.phonetrack.service

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SentSmsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun takenOnceAndOnlyWithItsId() {
        val id = SentSms.save(context, "Ann", "geo:1,2")
        assertNull(SentSms.take(context, "another"))
        val info = SentSms.take(context, id)!!
        assertEquals("Ann", info.from)
        assertEquals("geo:1,2", info.content)
        assertNull(SentSms.take(context, id))
    }

    @Test
    fun oldCopyLeavesTheBackedUpPreferences() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit(commit = true) {
            putString("smsinfoId", "x")
            putString("smsinfoContent", "geo:1,2")
            putString("smsinfoFrom", "Ann")
            putString("kept", "yes")
        }
        SentSms.removeOld(context)
        for (key in listOf("smsinfoId", "smsinfoContent", "smsinfoFrom")) assertFalse(key, prefs.contains(key))
        assertTrue(prefs.contains("kept"))
    }
}
