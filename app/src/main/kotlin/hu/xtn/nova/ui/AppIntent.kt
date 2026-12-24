package hu.xtn.nova.ui

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app, a notification or a link wants Nova to do. */
sealed interface AppIntent {
    data class OpenChat(val chatId: Long) : AppIntent
    data class Share(val text: String, val files: List<Uri>) : AppIntent
    data class JoinGroup(val link: String) : AppIntent

    companion object {
        fun of(intent: Intent): AppIntent? = when {
            // Opened from the recent apps, which repeats what Nova was once opened for.
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> null
            else -> ofAction(intent)
        }

        private fun ofAction(intent: Intent): AppIntent? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let(::ofLink)
            Intent.ACTION_SEND -> Share(
                intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)),
            )
            Intent.ACTION_SEND_MULTIPLE ->
                Share("", IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
            else -> null
        }

        fun ofLink(link: Uri): AppIntent? = when {
            link.scheme == "nova" -> link.schemeSpecificPart.removePrefix("chat/").toLongOrNull()?.let(::OpenChat)
            link.host == "invite.viber.com" -> JoinGroup(link.toString())
            else -> null
        }
    }
}
