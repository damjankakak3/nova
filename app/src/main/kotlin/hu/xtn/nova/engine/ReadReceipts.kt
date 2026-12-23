package hu.xtn.nova.engine

import hu.xtn.nova.account.Account
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.protocol.chat.ChatReadReply
import hu.xtn.nova.protocol.chat.GroupReadReply
import hu.xtn.nova.protocol.chat.chatRead
import hu.xtn.nova.protocol.chat.groupRead
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Tells the senders, and this account's other devices, what has been read. */
class ReadReceipts(
    account: Account,
    private val client: ViberClient,
    database: NovaDatabase,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val chats = database.chats()
    private val udid = account.credentials.udid

    fun start() = scope.launch {
        client.state.collectLatest { state ->
            if (state is ConnectionState.Online) chats.observeUnreportedReads().collect { it.forEach { chat -> report(chat) } }
        }
    }

    private suspend fun report(chat: Chat) = runCatchingNetwork {
        if (settings.settings.value.sendsReadReceipts) {
            if (chat.memberId != null) reportDirect(chat.memberId, chat.readToken) else reportGroup(chat.groupId!!, chat.readToken)
        }
        chats.setReadReported(chat.id, chat.readToken)
    }

    private suspend fun reportDirect(memberId: String, token: Long) {
        client.request(chatRead(udid, memberId, token)) {
            it.type == ChatReadReply.TYPE && ChatReadReply.read(it.body).lastToken == token
        }
    }

    private suspend fun reportGroup(groupId: Long, token: Long) {
        val sequence = client.nextSequence()
        client.request(groupRead(udid, groupId, token, sequence)) {
            it.type == GroupReadReply.TYPE && GroupReadReply.read(it.body).sequence == sequence
        }
    }
}
