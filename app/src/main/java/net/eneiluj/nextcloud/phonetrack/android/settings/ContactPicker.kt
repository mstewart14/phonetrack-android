package net.eneiluj.nextcloud.phonetrack.android.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsPickerSessionContract
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.Serializable

/** A phone number picked from the contacts. */
data class PickedNumber(
    /** Which contact it belongs to: numbers of one contact share it. */
    val contact: String,
    val name: String?,
    val number: String,
) : Serializable

/**
 * Picking phone numbers from the contacts with the system's picker, which hands over only what
 * was picked: no contacts permission. Android 17 has a picker for several contacts at once;
 * before it, one number at a time.
 */
object ContactPicker {

    private const val TAG = "ContactPicker"

    /** Android 17 (API 37): the contacts picker that can pick several. */
    val canPickSeveral: Boolean get() = Build.VERSION.SDK_INT >= 37

    fun intent(): Intent = if (canPickSeveral) severalIntent() else Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)

    @RequiresApi(37)
    private fun severalIntent() = Intent(ContactsPickerSessionContract.ACTION_PICK_CONTACTS)
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        // only contacts with a phone number are offered, and only their numbers come back
        .putStringArrayListExtra(ContactsPickerSessionContract.EXTRA_PICK_CONTACTS_REQUESTED_DATA_FIELDS, arrayListOf(Phone.CONTENT_ITEM_TYPE))

    /**
     * The numbers the picker returned (at [uri]), each once per contact; null if they can't be
     * read. The picker's grant is short-lived: read them at once.
     */
    fun read(context: Context, uri: Uri): List<PickedNumber>? = try {
        val picked = if (canPickSeveral) readSession(context, uri) else readOne(context, uri)
        // the same number written two ways in one contact
        picked?.distinctBy { it.contact to it.number.filter { c -> c.isDigit() || c == '+' } }
    } catch (e: Exception) {
        // the grant can be gone, or the provider can refuse
        Log.d(TAG, "picked contacts not read: ${e.message}")
        null
    }

    /** The legacy picker: one number, [uri] being its row. */
    private fun readOne(context: Context, uri: Uri): List<PickedNumber>? =
        context.contentResolver.query(uri, arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val number = cursor.getString(0)?.trim()?.takeIf { it.any(Char::isDigit) } ?: return@use null
            listOf(PickedNumber(uri.toString(), cursor.getString(1), number))
        }

    /** Android 17's picker: one session holding every picked contact's data rows (no selection allowed). */
    private fun readSession(context: Context, uri: Uri): List<PickedNumber>? {
        val columns = arrayOf(
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DATA1,
        )
        return context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            val key = cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
            val name = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            val type = cursor.getColumnIndex(ContactsContract.Data.MIMETYPE)
            val data = cursor.getColumnIndex(ContactsContract.Data.DATA1)
            val picked = ArrayList<PickedNumber>()
            while (cursor.moveToNext()) {
                if (type >= 0 && cursor.getString(type) != Phone.CONTENT_ITEM_TYPE) continue
                val number = cursor.getString(data)?.trim()?.takeIf { it.any(Char::isDigit) } ?: continue
                val contact = (if (key >= 0) cursor.getString(key) else null) ?: "row${cursor.position}"
                picked += PickedNumber(contact, if (name >= 0) cursor.getString(name) else null, number)
            }
            // counts only: numbers and names stay out of the log
            Log.d(TAG, "picked ${picked.size} numbers of ${picked.map { it.contact }.toSet().size} contacts")
            picked
        }
    }

    /** Some picked contact came with several numbers: the user chooses which to allow. */
    fun needsChoice(picked: List<PickedNumber>): Boolean = picked.groupBy { it.contact }.values.any { it.size > 1 }
}
