package hu.xtn.nova.ui

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutManagerCompat
import hu.xtn.nova.notification.ChatShortcuts

/** What another app, a notification or a link wants Nova to do. */
sealed interface AppIntent {
    data class OpenChat(val chatId: Long) : AppIntent
    /** [chatId] is set if a chat was already chosen in the share sheet of Android. */
    data class Share(val text: String, val files: List<Uri>, val chatId: Long?) : AppIntent
    data class JoinGroup(val link: String) : AppIntent

    companion object {
        fun of(intent: Intent): AppIntent? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let(::ofLink)
            Intent.ACTION_SEND -> Share(
                intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)),
                chosenChat(intent),
            )
            Intent.ACTION_SEND_MULTIPLE -> Share(
                "",
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty(),
                chosenChat(intent),
            )
            else -> null
        }

        private fun chosenChat(intent: Intent) = ChatShortcuts.chatId(intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID))

        fun ofLink(link: Uri): AppIntent? = when {
            link.scheme == "nova" -> link.schemeSpecificPart.removePrefix("chat/").toLongOrNull()?.let(::OpenChat)
            link.host == "invite.viber.com" -> JoinGroup(link.toString())
            else -> null
        }
    }
}
