package hu.xtn.nova.chat

import androidx.room.withTransaction
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.OutboxEntry
import hu.xtn.nova.data.PendingAction
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.data.plainText
import hu.xtn.nova.engine.withText
import hu.xtn.nova.media.Attachment
import hu.xtn.nova.protocol.chat.ChatAction
import hu.xtn.nova.protocol.chat.Mention
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import hu.xtn.nova.protocol.chat.RemoteFile
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.protocol.chat.withFile

/**
 * Everything a user can do in a chat. Changes are stored at once and shown immediately; the outbox tells
 * the server as soon as there is a connection.
 */
class ChatService(private val database: NovaDatabase) {
    private val chats = database.chats()
    private val messages = database.messages()
    private val outbox = database.outbox()

    /** Returns the id of the chat with a person. */
    suspend fun openDirect(memberId: String): Long = chats.direct(memberId).id

    suspend fun sendText(chatId: Long, text: String, mentions: List<Mention> = emptyList(), replyTo: Message? = null) =
        send(chatId, MessageContent.Text(text, mentions), replyTo)

    /** Sends [content]. Media also needs [localFile], which is uploaded unless the content already has a remote file. */
    suspend fun send(
        chatId: Long,
        content: MessageContent,
        replyTo: Message? = null,
        localFile: String? = null,
        thumbnail: ByteArray? = null,
        isForwarded: Boolean = false,
    ) = database.withTransaction {
        val chat = chats.find(chatId) ?: return@withTransaction
        val now = System.currentTimeMillis()
        val messageId = messages.insert(
            Message(
                chatId = chatId,
                token = null,
                senderId = null,
                sentAt = now,
                content = content,
                quote = replyTo?.toQuote(),
                status = MessageStatus.QUEUED,
                isForwarded = isForwarded,
                timerSeconds = chat.timerSeconds,
                localFile = localFile,
                thumbnail = thumbnail,
            ),
        )
        chats.touch(chatId, now)
        enqueue(chatId, messageId, content)
    }

    suspend fun send(chatId: Long, attachment: Attachment, replyTo: Message? = null) =
        send(chatId, attachment.content, replyTo, attachment.localFile, attachment.thumbnail)

    /** Sends a copy of [message], whose file has to be on this phone. */
    suspend fun forward(message: Message, chatIds: List<Long>) = chatIds.forEach { chatId ->
        val content = when (val original = message.content) {
            is MessageContent.Text -> original.copy(mentions = emptyList())
            is MessageContent.Poll -> original.copy(options = original.options.map { it.copy(token = 0) })
            else -> original.remoteFile?.let { original.withFile(RemoteFile(name = it.name, size = it.size, kind = it.kind)) } ?: original
        }
        send(chatId, content, localFile = message.localFile, thumbnail = message.thumbnail, isForwarded = true)
    }

    /** Tries a message again that could not be sent. */
    suspend fun retry(message: Message) = database.withTransaction {
        messages.setStatus(message.id, MessageStatus.QUEUED)
        enqueue(message.chatId, message.id, message.content)
    }

    suspend fun edit(message: Message, text: String, mentions: List<Mention> = emptyList()) = database.withTransaction {
        val token = message.token ?: return@withTransaction
        val content = message.content.withText(ChatAction.Edit(token, text, mentions))
        messages.update(message.copy(content = content, text = content.plainText(), editedAt = System.currentTimeMillis()))
        outbox.add(OutboxEntry(chatId = message.chatId, action = PendingAction.Edit(token, text, mentions)))
    }

    /** Sets this account's reaction, or removes it when [emoji] is the current one. */
    suspend fun react(message: Message, emoji: String) = database.withTransaction {
        val token = message.token ?: return@withTransaction
        val previous = messages.ownReaction(message.chatId, token)?.emoji
        val chosen = emoji.takeIf { it != previous }
        if (chosen == null) messages.removeReaction(message.chatId, token, "")
        else messages.putReaction(Reaction(message.chatId, token, "", chosen, System.currentTimeMillis()))
        outbox.add(OutboxEntry(chatId = message.chatId, action = PendingAction.React(token, chosen, previous)))
    }

    /** Votes for a poll option, or takes the vote back. */
    suspend fun vote(message: Message, optionToken: Long) = database.withTransaction {
        val poll = message.content as MessageContent.Poll
        if (!poll.allowsMultiple) {
            poll.options.filter { it.token != optionToken && messages.ownReaction(message.chatId, it.token) != null }
                .forEach { setVote(message, it.token) }
        }
        setVote(message, optionToken)
    }

    private suspend fun setVote(poll: Message, optionToken: Long) {
        val isChosen = messages.ownReaction(poll.chatId, optionToken) == null
        if (isChosen) messages.putReaction(Reaction(poll.chatId, optionToken, "", VOTE, System.currentTimeMillis()))
        else messages.removeReaction(poll.chatId, optionToken, "")
        val vote = PendingAction.Vote(poll.senderId.orEmpty(), optionToken, isChosen)
        outbox.add(OutboxEntry(chatId = poll.chatId, action = vote))
    }

    suspend fun deleteForMe(messageIds: List<Long>) = messages.delete(messageIds)

    suspend fun deleteForEveryone(message: Message) {
        val token = message.token ?: return deleteForMe(listOf(message.id))
        outbox.add(OutboxEntry(chatId = message.chatId, action = PendingAction.Delete(token)))
    }

    suspend fun markRead(chatId: Long) {
        val token = messages.latestIncomingToken(chatId) ?: 0
        chats.markRead(chatId, token)
        messages.startTimers(chatId, token, outgoing = false, System.currentTimeMillis())
    }

    suspend fun markUnread(chatId: Long) = chats.markUnread(chatId)
    suspend fun setDraft(chatId: Long, draft: String) = chats.setDraft(chatId, draft)
    suspend fun setPinned(chatId: Long, isPinned: Boolean) =
        chats.setPinned(chatId, if (isPinned) System.currentTimeMillis() else null)

    suspend fun setMuted(chatId: Long, until: Long) = chats.setMuted(chatId, until)
    suspend fun setArchived(chatId: Long, isArchived: Boolean) = chats.setArchived(chatId, isArchived)
    suspend fun setTimer(chatId: Long, seconds: Int) = database.withTransaction {
        chats.setTimer(chatId, seconds)
        outbox.add(OutboxEntry(chatId = chatId, action = PendingAction.SetTimer(seconds)))
    }

    suspend fun clearHistory(chatId: Long) = messages.deleteAll(chatId)
    suspend fun deleteChat(chatId: Long) = chats.delete(chatId)

    private suspend fun enqueue(chatId: Long, messageId: Long, content: MessageContent) {
        if (content is MessageContent.Poll) {
            content.options.indices.filter { content.options[it].token == 0L }
                .forEach { outbox.add(OutboxEntry(chatId = chatId, action = PendingAction.SendPollOption(messageId, it))) }
        }
        val needsUpload = content.remoteFile?.isUploaded == false
        outbox.add(OutboxEntry(chatId = chatId, action = PendingAction.SendMessage(messageId), isReady = !needsUpload))
    }

    private fun Message.toQuote() = Quote(checkNotNull(token), senderId.orEmpty(), content = content)

    private companion object {
        const val VOTE = "\uD83D\uDC4D" // thumbs up
    }
}
