package hu.xtn.nova.engine

import android.util.Log
import hu.xtn.nova.account.Account
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.protocol.chat.ChatReadReply
import hu.xtn.nova.protocol.chat.GroupReadReply
import hu.xtn.nova.protocol.chat.ReadReceiptsReply
import hu.xtn.nova.protocol.chat.chatRead
import hu.xtn.nova.protocol.chat.groupRead
import hu.xtn.nova.protocol.chat.setReadReceipts
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Tells the senders, and this account's other devices, what has been read. */
class ReadReceipts(
    private val account: Account,
    private val client: ViberClient,
    database: NovaDatabase,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val chats = database.chats()
    private val messages = database.messages()
    private val udid = account.credentials.udid

    fun start() = scope.launch {
        client.state.map { it is ConnectionState.Online }.distinctUntilChanged().collectLatest { isOnline ->
            if (isOnline) coroutineScope {
                // A linked device leaves the setting as it is on the phone until it is changed here.
                val changes = settings.settings.map { it.sendsReadReceipts }.distinctUntilChanged().drop(if (account.isLinked) 1 else 0)
                launch { changes.collect(::share) }
                chats.observeUnreportedReads().collect { it.forEach { chat -> report(chat) } }
            }
        }
    }

    /** The server keeps the setting for the account, and passes nothing on while it is off. */
    private suspend fun share(isOn: Boolean) = runCatchingNetwork {
        val reply = client.request(setReadReceipts(udid, isOn)) { it.type == ReadReceiptsReply.TYPE }
        if (!ReadReceiptsReply.read(reply.body).isAccepted) Log.w("Nova", "the server refused the setting for read receipts")
    }

    private suspend fun report(chat: Chat) = runCatchingNetwork {
        if (settings.settings.value.sendsReadReceipts) {
            val senders = messages.sendersBetween(chat.id, chat.reportedReadToken, chat.readToken)
            val hasTimer = senders.any { it.hasTimer }
            val isAccepted =
                if (chat.memberId != null) reportDirect(chat.memberId, chat.readToken, hasTimer)
                else reportGroup(chat.groupId!!, chat.readToken, senders.map { it.senderId }, hasTimer)
            if (!isAccepted) Log.w("Nova", "the server refused a read report")
        }
        chats.setReadReported(chat.id, chat.readToken)
    }

    private suspend fun reportDirect(memberId: String, token: Long, hasTimer: Boolean): Boolean {
        val reply = client.request(chatRead(udid, memberId, token, hasTimer, client.nextSequence())) {
            it.type == ChatReadReply.TYPE && ChatReadReply.read(it.body).lastToken == token
        }
        return ChatReadReply.read(reply.body).isAccepted
    }

    private suspend fun reportGroup(groupId: Long, token: Long, senders: List<String>, hasTimer: Boolean): Boolean {
        val reply = client.request(groupRead(udid, groupId, token, senders, hasTimer, client.nextSequence())) {
            it.type == GroupReadReply.TYPE && GroupReadReply.read(it.body).lastToken == token
        }
        return GroupReadReply.read(reply.body).isAccepted
    }
}
