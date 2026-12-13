package net.eneiluj.nextcloud.phonetrack.android.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactPickerTest {

    @Test
    fun aContactWithSeveralNumbersNeedsAChoice() {
        val alice = PickedNumber("a", "Alice", "+1 604 555 0101")
        val bob = PickedNumber("b", "Bob", "+44 20 7946 0000")
        assertFalse(ContactPicker.needsChoice(listOf(alice, bob)))
        assertTrue(ContactPicker.needsChoice(listOf(alice, bob, alice.copy(number = "+1 604 555 0199"))))
    }
}
