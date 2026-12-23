package hu.xtn.nova.engine

import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.data.ReceivedToken
import hu.xtn.nova.data.plainText
import hu.xtn.nova.protocol.chat.ChatAction
import hu.xtn.nova.protocol.chat.MessageContent

/** Who did something in a chat, and when. */
data class Origin(
    /** Null for what only this device noticed. */
    val token: Long?,
    /** Null when it happened on another device of this account. */
    val senderId: String?,
    val sentAt: Long,
    val timerSeconds: Int = 0,
    val thumbnail: ByteArray? = null,
)

/** Applies what other devices did to the stored chats. Call it inside the transaction that decrypted it. */
class MessageStore(database: NovaDatabase) {
    private val chats = database.chats()
    private val contacts = database.contacts()
    private val messages = database.messages()
    private val receivedTokens = database.receivedTokens()

    /** Returns the message if [action] added a new one. */
    suspend fun apply(chat: Chat, action: ChatAction, origin: Origin): Message? = when {
        chat.memberId != null && origin.senderId != null && contacts.find(chat.memberId)?.isBlocked == true -> null
        else -> applyWanted(chat, action, origin)
    }

    private suspend fun applyWanted(chat: Chat, action: ChatAction, origin: Origin): Message? = when (action) {
        is ChatAction.NewMessage -> add(chat, action, origin)
        is ChatAction.Resent -> {
            // The original will be delivered again until it is confirmed, but it stays unreadable.
            receivedTokens.add(ReceivedToken(action.originalToken, System.currentTimeMillis()))
            add(chat, action.message, origin.copy(token = action.originalToken, sentAt = action.sentAtMs))
        }
        is ChatAction.Edit -> null.also { edit(chat, action, origin) }
        is ChatAction.React -> null.also { react(chat.id, action.token, action.emoji, origin) }
        is ChatAction.PollOptionPosted -> null // the poll that follows repeats the text
    }

    suspend fun react(chatId: Long, token: Long, emoji: String?, origin: Origin) {
        val memberId = origin.senderId.orEmpty()
        if (emoji == null) messages.removeReaction(chatId, token, memberId)
        else messages.putReaction(Reaction(chatId, token, memberId, emoji, origin.sentAt))
    }

    /** Returns null if the call has been stored already. */
    suspend fun addCall(chat: Chat, call: MessageContent.Call, origin: Origin): Message? = insert(chat, origin, call)

    suspend fun addEvent(chat: Chat, event: MessageContent.Event, origin: Origin) = insert(chat, origin, event)

    /** Replaces a message that was deleted for everyone with a placeholder. */
    suspend fun delete(chatId: Long, token: Long) {
        val message = messages.findByToken(chatId, token) ?: return
        messages.update(
            message.copy(
                content = MessageContent.Text(""), text = "", quote = null, isDeleted = true, localFile = null, thumbnail = null,
            ),
        )
    }

    private suspend fun add(chat: Chat, action: ChatAction.NewMessage, origin: Origin) =
        insert(chat, origin, action.content, action)

    private suspend fun insert(
        chat: Chat,
        origin: Origin,
        content: MessageContent,
        action: ChatAction.NewMessage? = null,
    ): Message? {
        val message = Message(
            chatId = chat.id,
            token = origin.token,
            senderId = origin.senderId,
            sentAt = origin.sentAt,
            content = content,
            quote = action?.quote,
            status = if (origin.senderId == null) MessageStatus.SENT else MessageStatus.RECEIVED,
            isForwarded = action?.isForwarded == true,
            timerSeconds = origin.timerSeconds,
            thumbnail = origin.thumbnail?.takeIf { it.isNotEmpty() },
        )
        val id = messages.insert(message)
        if (id < 0) return null
        chats.touch(chat.id, origin.sentAt)
        // Answering from another device means that everything before has been read there.
        if (origin.senderId == null) chats.markRead(chat.id, origin.token ?: 0)
        return message.copy(id = id)
    }

    private suspend fun edit(chat: Chat, action: ChatAction.Edit, origin: Origin) {
        val message = messages.findByToken(chat.id, action.token) ?: return
        if (message.senderId != origin.senderId || message.isDeleted) return
        val content = message.content.withText(action)
        messages.update(message.copy(content = content, text = content.plainText(), editedAt = origin.sentAt))
    }
}

fun MessageContent.withText(edit: ChatAction.Edit): MessageContent = when (this) {
    is MessageContent.Photo -> copy(caption = edit.text)
    is MessageContent.Video -> copy(caption = edit.text)
    else -> MessageContent.Text(edit.text, edit.mentions)
}
