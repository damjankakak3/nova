package hu.xtn.nova.engine

import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.OutboxEntry
import hu.xtn.nova.data.PendingAction
import hu.xtn.nova.group.GroupService
import hu.xtn.nova.protocol.chat.DeletionReply
import hu.xtn.nova.protocol.chat.EventKind
import hu.xtn.nova.protocol.chat.GroupReactionReply
import hu.xtn.nova.protocol.chat.IncomingResendRequest
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.MessageEncoder
import hu.xtn.nova.protocol.chat.Quote
import hu.xtn.nova.protocol.chat.SetTimerReply
import hu.xtn.nova.protocol.chat.WireContent
import hu.xtn.nova.protocol.chat.deleteDirectMessage
import hu.xtn.nova.protocol.chat.deleteGroupMessage
import hu.xtn.nova.protocol.chat.groupReaction
import hu.xtn.nova.protocol.chat.plainGroupMessage
import hu.xtn.nova.protocol.chat.pollVote
import hu.xtn.nova.protocol.chat.resendAck
import hu.xtn.nova.protocol.chat.setTimer
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.e2e.OutgoingDirectMessage
import hu.xtn.nova.protocol.e2e.OutgoingGroupMessage
import hu.xtn.nova.protocol.e2e.SendReply
import hu.xtn.nova.protocol.e2e.sendReplyAck
import hu.xtn.nova.protocol.wire.Frame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Sends what waits in the database, chat by chat and in order, whenever there is a connection. An encrypted
 * message is stored before it is sent, so that after a lost reply the same bytes go out again: the server
 * recognizes them, and no key is used twice.
 */
class Outbox(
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
    private val outbox = database.outbox()
    private val chats = database.chats()
    private val messages = database.messages()
    private val encoder = MessageEncoder(account.memberId)
    private val resends = Cooldown(60 * 60_000)
    private val udid = account.credentials.udid

    /** Entries that were encrypted again because of outdated keys, which is worth only one try. */
    private val renewed = Cooldown(60 * 60_000)

    fun start() {
        client.on(IncomingResendRequest.TYPE) { sendAgain(IncomingResendRequest.read(it)) }
        scope.launch {
            client.state.collectLatest { state -> if (state is ConnectionState.Online) sendWaiting(state.clientId) }
        }
    }

    private suspend fun sendWaiting(clientId: Long) = coroutineScope {
        val wakeUps = HashMap<Long, Channel<Unit>>()
        outbox.observeWaitingChats().collect { chatIds ->
            for (chatId in chatIds) {
                val wakeUp = wakeUps.getOrPut(chatId) {
                    Channel<Unit>(Channel.CONFLATED).also { launch { for (signal in it) sendAll(chatId, clientId) } }
                }
                wakeUp.trySend(Unit)
            }
        }
    }

    private suspend fun sendAll(chatId: Long, clientId: Long) {
        while (true) {
            val chat = chats.find(chatId) ?: return
            val entry = outbox.next(chatId) ?: return
            try {
                send(entry, chat, clientId)
            } catch (failure: IOException) {
                Log.i("Nova", "sending is put off", failure)
                delay(RETRY_DELAY_MS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                refuse(entry, failure.toString()) // it would fail again, and hold up everything after it
            }
        }
    }

    private suspend fun send(entry: OutboxEntry, chat: Chat, clientId: Long) {
        val action = entry.action
        val groupId = chat.groupId
        when {
            action is PendingAction.Delete -> request(entry, DeletionReply.TYPE, { DeletionReply.read(it).run { sequence to isAccepted } }) {
                if (groupId != null) deleteGroupMessage(udid, groupId, action.token, it)
                else deleteDirectMessage(udid, chat.memberId!!, action.token, it)
            }

            action is PendingAction.SetTimer -> request(entry, SetTimerReply.TYPE, { SetTimerReply.read(it).run { sequence to isAccepted } }) {
                setTimer(chat.memberId, groupId, action.seconds, it)
            }

            action is PendingAction.Vote -> requestReaction(entry) {
                pollVote(udid, groupId!!, action.optionToken, action.pollSenderId.ifEmpty { account.memberId }, action.isChosen, it)
            }

            action is PendingAction.React && groupId != null -> {
                val target = messages.findByToken(chat.id, action.token) ?: return outbox.remove(entry.id)
                requestReaction(entry) {
                    groupReaction(
                        udid, groupId, action.token, target.senderId ?: account.memberId, action.emoji, action.previous, it,
                    )
                }
            }

            else -> sendMessage(entry, chat, clientId)
        }
    }

    private suspend fun requestReaction(entry: OutboxEntry, frame: (sequence: Long) -> Frame) =
        request(entry, GroupReactionReply.TYPE, { GroupReactionReply.read(it).run { sequence to isAccepted } }, frame)

    /** Sends something that may simply be repeated. */
    private suspend fun request(
        entry: OutboxEntry,
        replyType: Int,
        read: (ByteArray) -> Pair<Long, Boolean>,
        frame: (sequence: Long) -> Frame,
    ) {
        val sequence = client.nextSequence()
        val reply = client.request(frame(sequence)) { it.type == replyType && read(it.body).first == sequence }
        val (_, isAccepted) = read(reply.body)
        if (isAccepted) complete(entry, token = 0) else refuse(entry, "refused by the server")
    }

    private suspend fun sendMessage(entry: OutboxEntry, chat: Chat, clientId: Long) {
        val packet = entry.packet?.let { Packet(entry.sequence, Frame(entry.packetType!!, it)) }
            ?: prepare(entry, chat, clientId)
            ?: return outbox.remove(entry.id)
        val reply = client.request(packet.frame) {
            it.type == SendReply.TYPE && SendReply.read(it.body).sequence == packet.sequence
        }.let { SendReply.read(it.body) }

        val hasOldKeys = reply.needsNewKeys && !(chat.isGroup && reply.isAccepted)
        if (hasOldKeys) Log.i("Nova", "the server wants newer keys: ${reply.outcome}")
        when {
            hasOldKeys && renewed.tryUse(entry.id) -> {
                if (chat.isGroup) {
                    groups.refresh(chat.groupId!!)
                    groupKeys.request(chat.groupId)
                } else {
                    keyExchange.refresh(chat.memberId!!)
                    keyExchange.refresh(account.memberId)
                }
                outbox.setPacket(entry.id, sequence = 0, packetType = null, packet = null)
            }
            reply.isAccepted -> complete(entry, reply.token)
            else -> refuse(entry, reply.outcome)
        }
        if (reply.token != 0L) client.send(sendReplyAck(udid, reply.token))
    }

    private class Packet(val sequence: Long, val frame: Frame)

    /** Encrypts and stores the packet for [entry]. Null if what it refers to has been deleted meanwhile. */
    private suspend fun prepare(entry: OutboxEntry, chat: Chat, clientId: Long): Packet? {
        if (chat.memberId != null) keyExchange.sessions(chat.memberId) else if (!chat.isCommunity) groups.ensureKey(chat.groupId!!)
        return database.withTransaction {
            val content = encode(entry.action, chat) ?: return@withTransaction null
            val sequence = client.nextSequence()
            val now = System.currentTimeMillis()
            // The timer is for messages; changes to them take effect at once anyway.
            val timer = if (entry.action is PendingAction.SendMessage) chat.timerSeconds else 0
            val frame = when {
                chat.memberId != null -> {
                    val message = OutgoingDirectMessage.encrypt(
                        chat.memberId, sequence, content, now, timer,
                        recipientSessions = keyExchange.known(chat.memberId),
                        ownSessions = keyExchange.known(account.memberId),
                    )
                    keyExchange.store(chat.memberId, message.recipientSessions)
                    keyExchange.store(account.memberId, message.ownSessions)
                    message.frame
                }
                chat.isCommunity -> plainGroupMessage(udid, chat.groupId!!, sequence, content, now)
                else -> {
                    val key = checkNotNull(groupKeys.find(chat.groupId!!))
                    val message = OutgoingGroupMessage.encrypt(chat.groupId, sequence, content, now, timer, clientId, key)
                    groupKeys.store(chat.groupId, message.key)
                    message.frame
                }
            }
            outbox.setPacket(entry.id, sequence, frame.type, frame.body)
            Packet(sequence, frame)
        }
    }

    private suspend fun encode(action: PendingAction, chat: Chat): WireContent? = when (action) {
        is PendingAction.SendMessage -> messages.find(action.messageId)?.let { encode(it, chat) }
        is PendingAction.Resend -> messages.find(action.messageId)?.let {
            encode(it, chat, MessageEncoder.Original(checkNotNull(it.token), it.sentAt))
        }
        is PendingAction.SendPollOption -> (messages.find(action.messageId)?.content as? MessageContent.Poll)
            ?.let { encoder.pollOption(it.options[action.index].text, chat.groupId!!) }
        is PendingAction.Edit -> encoder.edit(action.token, action.text, action.mentions)
        is PendingAction.React -> messages.findByToken(chat.id, action.token)?.let {
            encoder.reaction(Quote(action.token, it.senderId.orEmpty(), content = it.content), action.emoji, action.previous)
        }
        is PendingAction.Vote, is PendingAction.Delete, is PendingAction.SetTimer -> error("not a message")
    }

    private fun encode(message: Message, chat: Chat, original: MessageEncoder.Original? = null): WireContent {
        val poll = message.content as? MessageContent.Poll
        require(poll == null || poll.options.all { it.token != 0L }) { "an option of the poll was not accepted" }
        return encoder.message(message.content, chat.groupId, message.quote, message.isForwarded, message.thumbnail, original)
    }

    private suspend fun complete(entry: OutboxEntry, token: Long) = database.withTransaction {
        outbox.remove(entry.id)
        when (val action = entry.action) {
            is PendingAction.SendMessage -> messages.find(action.messageId)?.let { message ->
                messages.update(message.copy(token = token, status = MessageStatus.SENT))
                messages.startTimers(entry.chatId, token, outgoing = true, System.currentTimeMillis())
            }
            is PendingAction.SendPollOption -> messages.find(action.messageId)?.let { message ->
                val poll = message.content as MessageContent.Poll
                val options = poll.options.mapIndexed { index, option -> if (index == action.index) option.copy(token = token) else option }
                messages.update(message.copy(content = poll.copy(options = options)))
            }
            is PendingAction.Resend -> messages.find(action.messageId)?.token?.let { messageStore.addCopy(copy = token, original = it) }
            is PendingAction.Delete -> messageStore.delete(entry.chatId, action.token)
            is PendingAction.SetTimer -> chats.find(entry.chatId)?.let { chat ->
                val event = MessageContent.Event(EventKind.TIMER_CHANGED, value = "${action.seconds}")
                messageStore.addEvent(chat, event, Origin(token = null, senderId = null, System.currentTimeMillis()))
            }
            else -> Unit
        }
    }

    private suspend fun refuse(entry: OutboxEntry, reason: String) = database.withTransaction {
        Log.w("Nova", "${entry.action::class.simpleName} was not sent: $reason")
        outbox.remove(entry.id)
        (entry.action as? PendingAction.SendMessage)?.let { messages.setStatus(it.messageId, MessageStatus.FAILED) }
    }

    private suspend fun sendAgain(request: IncomingResendRequest) {
        client.send(resendAck(request))
        val memberId = contacts.resolve(request.memberId)
        for (token in request.messageTokens) {
            val message = messages.findByToken(token)?.takeIf { it.senderId == null && !it.isDeleted } ?: continue
            val chat = chats.find(message.chatId) ?: continue
            if (!mayRead(memberId, chat) || !resends.tryUse(token)) continue
            outbox.add(OutboxEntry(chatId = chat.id, action = PendingAction.Resend(message.id)))
        }
    }

    /** Only those who were meant to read a message may ask for it. */
    private suspend fun mayRead(memberId: String, chat: Chat): Boolean =
        memberId == account.memberId || memberId == chat.memberId ||
            chat.isGroup && database.contacts().members(chat.id).any { it.memberId == memberId }

    private companion object {
        const val RETRY_DELAY_MS = 5_000L
    }
}
