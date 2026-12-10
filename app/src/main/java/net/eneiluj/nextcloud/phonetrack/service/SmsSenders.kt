package net.eneiluj.nextcloud.phonetrack.service

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import java.util.Locale

/** Which phone numbers may send SMS commands (Settings → Who can send commands). */
object SmsSenders {

    private const val TAG = "SmsSenders"

    enum class Mode(val value: String) {
        ANYONE("anyone"),

        /** Contacts and the allowed numbers: the default. */
        CONTACTS("contacts"),

        /** Only the allowed numbers. */
        ALLOWED("allowed"),
        ;

        companion object {
            fun of(value: String?) = entries.firstOrNull { it.value == value } ?: CONTACTS
        }
    }

    private fun prefs(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    fun mode(context: Context): Mode = Mode.of(prefs(context).getString(context.getString(R.string.pref_key_sms_senders), null))

    /** The numbers that may always send commands, as entered. */
    fun allowedNumbers(context: Context): List<String> =
        prefs(context).getString(context.getString(R.string.pref_key_sms_allowed_numbers), null)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    fun setAllowedNumbers(context: Context, numbers: List<String>) = prefs(context).edit {
        putString(context.getString(R.string.pref_key_sms_allowed_numbers), numbers.joinToString("\n"))
    }

    fun canReadContacts(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Whether a command from [from] is to be carried out. */
    fun isAllowed(context: Context, from: String): Boolean {
        val mode = mode(context)
        if (mode == Mode.ANYONE) return true
        if (allowedNumbers(context).any { sameNumber(context, it, from) }) return true
        return mode == Mode.CONTACTS && isContact(context, from)
    }

    /** Whether two numbers are the same phone, as the phone itself compares them (country code optional). */
    fun sameNumber(context: Context, a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PhoneNumberUtils.areSamePhoneNumber(a, b, countryIso(context))
        } else {
            @Suppress("DEPRECATION")
            PhoneNumberUtils.compare(a, b)
        }
    }

    private fun countryIso(context: Context): String {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val iso = telephony?.networkCountryIso?.takeIf { it.isNotEmpty() } ?: telephony?.simCountryIso
        return (iso?.takeIf { it.isNotEmpty() } ?: Locale.getDefault().country).lowercase(Locale.ROOT)
    }

    /** In the phone's contacts; false without the contacts permission. */
    private fun isContact(context: Context, number: String): Boolean {
        if (!canReadContacts(context)) {
            Log.d(TAG, "no contacts permission: only allowed numbers can send commands")
            return false
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.count > 0 } ?: false
        } catch (e: Exception) {
            Log.d(TAG, "contacts lookup failed: ${e.message}")
            false
        }
    }
}
