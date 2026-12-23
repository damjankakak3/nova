package hu.xtn.nova.engine

import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.ReceivedToken
import hu.xtn.nova.protocol.chat.EventKind
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.TimerEvent
import hu.xtn.nova.protocol.chat.timerEventAck
import hu.xtn.nova.protocol.client.ViberClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/** Takes note of the timers others set, and deletes messages whose time is up. */
class MessageTimers(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val contacts: ContactService,
    private val messageStore: MessageStore,
    private val mediaDirectory: File,
    private val scope: CoroutineScope,
) {
    private val chats = database.chats()
    private val messages = database.messages()

    fun start() {
        client.on(TimerEvent.TYPE) { receive(TimerEvent.read(it)) }
        scope.launch {
            messages.observeNextExpiry().collectLatest { next ->
                if (next == null) return@collectLatest
                delay(next - System.currentTimeMillis())
                deleteExpired()
            }
        }
    }

    private suspend fun deleteExpired() {
        val expired = messages.expired(System.currentTimeMillis())
        expired.mapNotNull { it.localFile }.forEach { File(mediaDirectory, it).delete() }
        messages.delete(expired.map { it.id })
    }

    private suspend fun receive(event: TimerEvent) {
        val memberId = contacts.resolve(event.memberId)
        database.withTransaction {
            val isNew = database.receivedTokens().add(ReceivedToken(event.token, System.currentTimeMillis())) >= 0
            if (!isNew || event.kind == TimerEvent.Kind.OTHER) return@withTransaction
            val chat = if (event.groupId != 0L) chats.group(event.groupId) else chats.direct(memberId)
            if (event.kind != TimerEvent.Kind.SCREENSHOT_TAKEN) chats.setTimer(chat.id, event.timerSeconds)
            val line = when (event.kind) {
                TimerEvent.Kind.TIMER_CHANGED -> MessageContent.Event(EventKind.TIMER_CHANGED, value = "${event.timerSeconds}")
                TimerEvent.Kind.SCREENSHOT_TAKEN -> MessageContent.Event(EventKind.SCREENSHOT_TAKEN)
                else -> return@withTransaction
            }
            val senderId = memberId.takeUnless { it == account.memberId }
            messageStore.addEvent(chat, line, Origin(event.token, senderId, System.currentTimeMillis()))
        }
        client.send(timerEventAck(event))
    }
}
