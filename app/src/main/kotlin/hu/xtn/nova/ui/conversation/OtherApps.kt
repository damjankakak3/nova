package hu.xtn.nova.ui.conversation

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.webkit.MimeTypeMap
import hu.xtn.nova.data.Contact

/** Starts another app. Returns false if there is none for this. */
fun Context.start(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
}

fun Context.view(uri: Uri, name: String): Boolean =
    start(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

fun Context.share(uri: Uri, name: String) {
    val intent = Intent(Intent.ACTION_SEND).setType(mimeType(name)).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(null, uri) // carries the permission through the chooser
    start(Intent.createChooser(intent, null))
}

fun Context.copy(text: String) =
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

/** Opens the address book to save [contact] there. */
fun Context.saveContact(contact: Contact) = start(
    Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
        .putExtra(ContactsContract.Intents.Insert.NAME, contact.name).putExtra(ContactsContract.Intents.Insert.PHONE, contact.phone),
)

fun mimeType(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"
