package hu.xtn.nova.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import hu.xtn.nova.chat.withoutTracking
import hu.xtn.nova.container

/** Answers a message or marks a chat as read from its notification. */
class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = context.container.session.value ?: return
        val chatId = intent.data?.schemeSpecificPart?.toLongOrNull() ?: return
        val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString()?.trim()
        val pending = goAsync()
        session.launch {
            try {
                if (intent.action == REPLY && !reply.isNullOrEmpty()) session.chats.sendText(chatId, withoutTracking(reply))
                session.chats.markRead(chatId)
                session.notifications.cancel(chatId)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val REPLY = "reply"
        const val MARK_READ = "mark_read"
        const val TEXT = "text"
    }
}
