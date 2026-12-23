package hu.xtn.nova.contact

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The contacts stored on this phone. */
class AddressBook(private val context: Context) {
    val isAccessible: Boolean
        get() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Names by phone number in international format. Numbers without a country code belong to [country]. */
    suspend fun read(country: String): Map<String, String> = withContext(Dispatchers.IO) {
        if (!isAccessible) return@withContext emptyMap()
        val columns = arrayOf(Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.DISPLAY_NAME)
        context.contentResolver.query(Phone.CONTENT_URI, columns, null, null, null)?.use { rows ->
            buildMap {
                while (rows.moveToNext()) {
                    val number = rows.getString(1) ?: PhoneNumberUtils.formatNumberToE164(rows.getString(0).orEmpty(), country)
                    val name = rows.getString(2)
                    if (number != null && !name.isNullOrBlank()) put(number, name)
                }
            }
        }.orEmpty()
    }
}
