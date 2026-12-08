package net.eneiluj.nextcloud.phonetrack.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColorPickerDialogTest {

    @Test
    fun parsesColourCodes() {
        assertEquals(0xFF0082C9.toInt(), ColorPickerDialog.parseHex("#0082C9"))
        assertEquals(0xFF0082C9.toInt(), ColorPickerDialog.parseHex(" 0082c9 "))
        assertEquals(0xFFFF0000.toInt(), ColorPickerDialog.parseHex("#f00"))
        for (bad in listOf("", "#", "#12345", "#1234567", "#GG0000", "red")) assertNull(bad, ColorPickerDialog.parseHex(bad))
    }

    @Test
    fun formatsColourCodes() {
        assertEquals("#0082C9", ColorPickerDialog.toHex(0xFF0082C9.toInt()))
        assertEquals("#000000", ColorPickerDialog.toHex(0xFF000000.toInt()))
        assertEquals("#0082C9", ColorPickerDialog.toHex(0x000082C9)) // alpha is dropped
    }
}
