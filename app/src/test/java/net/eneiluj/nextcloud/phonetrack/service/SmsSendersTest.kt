package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsSendersTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

    @Before
    fun clean() {
        prefs.edit(commit = true) { clear() }
        // no contacts permission: only the allowed numbers count in contacts mode
        shadowOf(context as Application).denyPermissions(Manifest.permission.READ_CONTACTS)
    }

    private fun mode(mode: SmsSenders.Mode) =
        prefs.edit(commit = true) { putString(context.getString(R.string.pref_key_sms_senders), mode.value) }

    @Test
    fun contactsAndAllowedNumbersIsTheDefault() {
        assertEquals(SmsSenders.Mode.CONTACTS, SmsSenders.mode(context))
        assertFalse("not a contact, not allowed", SmsSenders.isAllowed(context, "+16045550101"))
    }

    @Test
    fun anyoneMeansAnyone() {
        mode(SmsSenders.Mode.ANYONE)
        assertTrue(SmsSenders.isAllowed(context, "+16045550101"))
        assertTrue(SmsSenders.isAllowed(context, "AMAZON"))
    }

    @Test
    fun allowedNumbersMatchWithOrWithoutTheCountryCode() {
        mode(SmsSenders.Mode.ALLOWED)
        SmsSenders.setAllowedNumbers(context, listOf("604-555-0101", " ", "+44 20 7946 0000"))
        assertEquals(listOf("604-555-0101", "+44 20 7946 0000"), SmsSenders.allowedNumbers(context))
        assertTrue(SmsSenders.isAllowed(context, "+16045550101"))
        assertTrue(SmsSenders.isAllowed(context, "6045550101"))
        assertTrue(SmsSenders.isAllowed(context, "+442079460000"))
        assertFalse(SmsSenders.isAllowed(context, "+16045550102"))
    }

    @Test
    fun allowedNumbersAlsoCountInContactsMode() {
        SmsSenders.setAllowedNumbers(context, listOf("+16045550101"))
        assertTrue(SmsSenders.isAllowed(context, "+16045550101"))
        assertFalse(SmsSenders.isAllowed(context, "+16045550199"))
    }

    @Test
    fun helpListsEveryCommandWithTheKeyword() {
        val help = SmsListener.helpText(context, "track me")
        for (command in listOf("alarm", "startlogjobs", "stoplogjobs", "createlogjob", "help")) {
            assertTrue(command, help.contains("track me $command"))
        }
    }
}
