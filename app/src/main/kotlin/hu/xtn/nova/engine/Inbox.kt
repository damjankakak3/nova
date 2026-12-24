package hu.xtn.nova.engine

import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.ReceivedToken
import hu.xtn.nova.group.GroupService
import hu.xtn.nova.protocol.chat.ChatAction
import hu.xtn.nova.protocol.chat.ChatReadEvent
import hu.xtn.nova.protocol.chat.DeliveryReceipt
import hu.xtn.nova.protocol.chat.GroupReadEvent
import hu.xtn.nova.protocol.chat.IncomingDeletion
import hu.xtn.nova.protocol.chat.IncomingGroupReaction
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.PlainDirectMessage
import hu.xtn.nova.protocol.chat.PlainGroupMessage
import hu.xtn.nova.protocol.chat.Quote
import hu.xtn.nova.protocol.chat.WireContent
import hu.xtn.nova.protocol.chat.chatReadEventAck
import hu.xtn.nova.protocol.chat.decodeMessage
import hu.xtn.nova.protocol.chat.deletionAck
import hu.xtn.nova.protocol.chat.deliveryReceiptAck
import hu.xtn.nova.protocol.chat.groupReactionAck
import hu.xtn.nova.protocol.chat.groupReadEventAck
import hu.xtn.nova.protocol.chat.resendRequest
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.e2e.IncomingDirectMessage
import hu.xtn.nova.protocol.e2e.IncomingGroupMessage
import hu.xtn.nova.protocol.e2e.PeerSession
import hu.xtn.nova.protocol.e2e.messageReceivedAck
import hu.xtn.nova.protocol.wire.Frame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Stores what others send. A message is decrypted and stored in one transaction together with the keys it
 * used up, and confirmed only after that. Whatever goes wrong in between, the server delivers it again.
 */
class Inbox(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val contacts: ContactService,
    private val groups: GroupService,
    private val keyExchange: KeyExchange,
    private val groupKeys: GroupKeys,
    private val messageStore: MessageStore,
    private val scope: CoroutineScope,
) {
    private val chats = database.chats()
    private val messages = database.messages()
    private val keys = database.keys()
    private val resends = Cooldown(60 * 60_000)
    private val udid = account.credentials.udid

    private val _arrivals = MutableSharedFlow<Message>(extraBufferCapacity = 100)

    /** New messages from others, after they have been stored. */
    val arrivals: SharedFlow<Message> = _arrivals.asSharedFlow()

    fun register() {
        client.on(IncomingDirectMessage.TYPE) { receive(IncomingDirectMessage.read(it)) }
        client.on(IncomingGroupMessage.TYPE) { receive(IncomingGroupMessage.read(it)) }
        client.on(PlainDirectMessage.TYPE) { receive(PlainDirectMessage.read(it)) }
        client.on(PlainGroupMessage.TYPE) { receive(PlainGroupMessage.read(it)) }
        client.on(IncomingGroupReaction.TYPE) { receive(IncomingGroupReaction.read(it)) }
        client.on(IncomingDeletion.TYPE) { receive(IncomingDeletion.read(it)) }
        client.on(DeliveryReceipt.TYPE) { receive(DeliveryReceipt.read(it)) }
        client.on(ChatReadEvent.TYPE) { receive(ChatReadEvent.read(it)) }
        client.on(GroupReadEvent.TYPE) { receive(GroupReadEvent.read(it)) }
    }

    private suspend fun receive(incoming: IncomingDirectMessage) {
        val memberId = contacts.resolve(incoming.memberId)
        val senderId = if (incoming.isFromOwnDevice) account.memberId else memberId
        try {
            once(incoming.token, messageReceivedAck(incoming.token)) {
                val decrypted = decrypt(incoming, setOf(memberId, senderId))
                val origin = Origin(
                    incoming.token, senderId.orNullIfSelf(), incoming.sentAtMs, incoming.timerSeconds, decrypted.thumbnail,
                )
                messageStore.apply(chats.direct(memberId), read(decrypted), origin)
            }
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is IOException) throw failure
            Log.i("Nova", "cannot read a direct message", failure)
            val origin = Origin(incoming.token, senderId.orNullIfSelf(), incoming.sentAtMs, incoming.timerSeconds)
            keepPlace(origin) { chats.direct(memberId) }
            if (failure is DecryptionFailed) {
                keyExchange.repair(senderId, incoming.sessionId, incoming.token)
                requestAgain(senderId, incoming.token)
            }
            if (System.currentTimeMillis() - incoming.sentAtMs > LONGEST_WAIT_MS) once(incoming.token, messageReceivedAck(incoming.token)) { null }
        }
        contacts.learn(memberId, if (incoming.isFromOwnDevice) "" else incoming.senderName)
    }

    /** What another device of this account sent is encrypted for the session with the recipient or with that device. */
    private suspend fun decrypt(incoming: IncomingDirectMessage, memberIds: Set<String>): WireContent {
        for (memberId in memberIds) {
            val session = keys.session(memberId, incoming.sessionId) ?: continue
            val decrypted = incoming.decrypt(PeerSession.decode(session.state))
            keyExchange.store(memberId, listOf(decrypted.session))
            return decrypted.content
        }
        throw DecryptionFailed("no session with the sending device")
    }

    private suspend fun receive(incoming: IncomingGroupMessage) {
        val senderId = contacts.resolve(incoming.senderId)
        try {
            once(incoming.token, messageReceivedAck(incoming.token)) {
                val key = groupKeys.find(incoming.groupId) ?: throw DecryptionFailed("no key for the group")
                val decrypted = incoming.decrypt(key)
                groupKeys.store(incoming.groupId, decrypted.key)
                val origin = Origin(
                    incoming.token, senderId.orNullIfSelf(), incoming.sentAtMs, incoming.timerSeconds, decrypted.content.thumbnail,
                )
                messageStore.apply(chats.group(incoming.groupId), read(decrypted.content), origin)
            }
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is IOException) throw failure
            Log.i("Nova", "cannot read a group message", failure)
            val origin = Origin(incoming.token, senderId.orNullIfSelf(), incoming.sentAtMs, incoming.timerSeconds)
            keepPlace(origin) { chats.group(incoming.groupId) }
            if (failure is DecryptionFailed) {
                groupKeys.request(incoming.groupId)
                requestAgain(senderId, incoming.token)
                client.send(incoming.undecryptableAck())
            }
        }
        contacts.learn(senderId, incoming.senderName)
        groups.learn(incoming.groupId)
    }

    private suspend fun receive(incoming: PlainDirectMessage) {
        val memberId = contacts.resolve(incoming.memberId)
        once(incoming.token, messageReceivedAck(incoming.token)) {
            val senderId = memberId.takeUnless { incoming.isFromOwnDevice }
            val origin = Origin(incoming.token, senderId, incoming.sentAtMs, incoming.timerSeconds, incoming.content.thumbnail)
            messageStore.apply(chats.direct(memberId), read(incoming.content), origin)
        }
        contacts.learn(memberId, if (incoming.isFromOwnDevice) "" else incoming.senderName)
    }

    private suspend fun receive(incoming: PlainGroupMessage) {
        val senderId = contacts.resolve(incoming.senderId)
        once(incoming.token, messageReceivedAck(incoming.token)) {
            val origin = Origin(
                incoming.token, senderId.takeUnless { incoming.isFromOwnDevice }?.orNullIfSelf(), incoming.sentAtMs,
                incoming.timerSeconds, incoming.content.thumbnail,
            )
            messageStore.apply(chats.group(incoming.groupId), read(incoming.content), origin)
        }
        contacts.learn(senderId, incoming.senderName)
        groups.learn(incoming.groupId)
    }

    private suspend fun receive(reaction: IncomingGroupReaction) {
        val memberId = contacts.resolve(reaction.memberId).takeUnless { reaction.isOwn }?.orNullIfSelf()
        once(reaction.token, groupReactionAck(reaction)) {
            val chat = chats.group(reaction.groupId)
            messageStore.react(chat.id, reaction.messageToken, reaction.emoji, Origin(reaction.token, memberId, reaction.timeMs))
            null
        }
    }

    private suspend fun receive(deletion: IncomingDeletion) {
        val chat = if (deletion.groupId != 0L) chats.findGroup(deletion.groupId) else chats.findDirect(contacts.resolve(deletion.memberId))
        if (chat != null) messageStore.delete(chat.id, deletion.token)
        client.send(deletionAck(udid, deletion))
    }

    private suspend fun receive(receipt: DeliveryReceipt) {
        val token = messageStore.originalOf(receipt.token)
        messages.findByToken(token)?.let { message ->
            if (receipt.isRead) messages.advanceStatus(message.chatId, token, MessageStatus.READ, UNREAD)
            else messages.advanceStatus(message.chatId, token, MessageStatus.DELIVERED, listOf(MessageStatus.SENT))
        }
        if (receipt.needsAck) client.send(deliveryReceiptAck(receipt.token))
    }

    private suspend fun receive(event: ChatReadEvent) {
        chats.findDirect(contacts.resolve(event.memberId))?.let { onRead(it.id, event.lastToken, event.isReadBySelf, event.isReadByOthers) }
        client.send(chatReadEventAck(udid, event))
    }

    private suspend fun receive(event: GroupReadEvent) {
        chats.findGroup(event.groupId)?.let { onRead(it.id, event.lastToken, event.isReadBySelf, event.isReadByOthers) }
        client.send(groupReadEventAck(udid, event))
    }

    private suspend fun onRead(chatId: Long, token: Long, bySelf: Boolean, byOthers: Boolean) {
        if (bySelf) markRead(chatId, token)
        if (byOthers) messages.advanceStatus(chatId, token, MessageStatus.READ, UNREAD)
    }

    private suspend fun markRead(chatId: Long, token: Long) = database.withTransaction {
        chats.markRead(chatId, token)
        chats.setReadReported(chatId, token)
        messages.startTimers(chatId, token, outgoing = false, System.currentTimeMillis())
    }

    /** Runs [apply] unless [token] was delivered before, and confirms it in either case. */
    private suspend fun once(token: Long, ack: Frame, apply: suspend () -> Message?) {
        val message = database.withTransaction {
            val isNew = database.receivedTokens().add(ReceivedToken(token, System.currentTimeMillis())) >= 0
            if (isNew) apply() else null
        }
        client.send(ack)
        if (message?.senderId != null) _arrivals.emit(message)
    }

    /** Shows that there is a message which cannot be read. Tells about it only if it stays that way. */
    private suspend fun keepPlace(origin: Origin, chat: suspend () -> Chat) {
        val message = database.withTransaction {
            messageStore.apply(chat(), ChatAction.NewMessage(MessageContent.Unreadable), origin)
        } ?: return
        if (message.senderId != null) scope.launch {
            delay(REPAIR_TIME_MS)
            if (messages.find(message.id)?.content == MessageContent.Unreadable) _arrivals.emit(message)
        }
    }

    private suspend fun requestAgain(senderId: String, token: Long) {
        if (resends.tryUse(token)) client.send(resendRequest(senderId, token, client.nextSequence()))
    }

    private suspend fun read(content: WireContent): ChatAction = resolved(decodeMessage(content))

    private suspend fun resolved(action: ChatAction): ChatAction = when (action) {
        is ChatAction.NewMessage -> action.copy(quote = action.quote?.resolved())
        is ChatAction.Resent -> action.copy(action = resolved(action.action))
        else -> action
    }

    private suspend fun Quote.resolved() = copy(senderId = contacts.resolve(senderId).orNullIfSelf().orEmpty())

    private fun String.orNullIfSelf(): String? = takeUnless { it == account.memberId }

    private companion object {
        /** Usually long enough to get new keys and the message once more. */
        const val REPAIR_TIME_MS = 30_000L

        /** The server delivers an unreadable message again and again for as long. */
        const val LONGEST_WAIT_MS = 24 * 60 * 60_000L
        val UNREAD = listOf(MessageStatus.SENT, MessageStatus.DELIVERED)
    }
}
