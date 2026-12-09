package net.eneiluj.nextcloud.phonetrack.service

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmsListenerTest {
    @Test
    fun oneWordKeyword() {
        assertArrayEquals(arrayOf<String>(), SmsListener.commandWords("PhoneTrack", "phonetrack"))
        assertArrayEquals(arrayOf("alarm", "30"), SmsListener.commandWords("phonetrack alarm 30", "phonetrack"))
        assertNull(SmsListener.commandWords("phonetracker", "phonetrack"))
        assertNull(SmsListener.commandWords("hi phonetrack", "phonetrack"))
    }

    @Test
    fun severalWordKeywordWithStraySpaces() {
        val keyword = "where are u? " // saved with a trailing space
        assertArrayEquals(arrayOf<String>(), SmsListener.commandWords("where are u?", keyword))
        assertArrayEquals(arrayOf<String>(), SmsListener.commandWords("  Where  are U? ", keyword))
        assertArrayEquals(arrayOf("startlogjobs", "Around", "Town"), SmsListener.commandWords("where are u? startlogjobs Around  Town", keyword))
        assertNull(SmsListener.commandWords("where are you?", keyword))
        assertNull(SmsListener.commandWords("where", keyword))
    }

    @Test
    fun blankKeywordMatchesNothing() {
        assertNull(SmsListener.commandWords("anything", "  "))
    }
}
