package hu.xtn.nova.contact

import android.util.Log
import hu.xtn.nova.account.Account
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.engine.runCatchingNetwork
import hu.xtn.nova.protocol.chat.GroupPeerTyping
import hu.xtn.nova.protocol.chat.PeerTyping
import hu.xtn.nova.protocol.chat.groupTyping
import hu.xtn.nova.protocol.chat.typing
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.contact.OnlineStatusReply
import hu.xtn.nova.protocol.contact.Presence
import hu.xtn.nova.protocol.contact.PresenceReply
import hu.xtn.nova.protocol.contact.presenceQuery
import hu.xtn.nova.protocol.contact.shareOnlineStatus
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Someone who is typing in a direct chat ([groupId] is null) or in a group. */
data class Typist(val memberId: String, val groupId: Long?)

/** Who is online and who is typing. Nothing of this is stored. */
class PresenceService(
    account: Account,
    private val client: ViberClient,
    private val contacts: ContactService,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val udid = account.credentials.udid

    /** With the time the last sign of typing came at. */
    private val typists = MutableStateFlow(emptyMap<Typist, Long>())
    private val _typing = MutableStateFlow(emptySet<Typist>())

    val typing: StateFlow<Set<Typist>> = _typing.asStateFlow()

    fun register() {
        client.on(PeerTyping.TYPE) { body ->
            val event = PeerTyping.read(body)
            note(Typist(contacts.resolve(event.memberId), groupId = null), event.isTyping)
        }
        client.on(GroupPeerTyping.TYPE) { body ->
            val event = GroupPeerTyping.read(body)
            note(Typist(contacts.resolve(event.memberId), event.groupId), event.isTyping)
        }
    }

    /** Hides or shows the online status, on every connection anew until the server has accepted it. */
    fun start() = scope.launch {
        client.state.map { it is ConnectionState.Online }.distinctUntilChanged().collectLatest { isOnline ->
            if (isOnline) settings.settings.map { it.isInvisible to it.isInvisibleOnServer }.distinctUntilChanged()
                .collect { (isWanted, isSo) -> if (isWanted != isSo) setInvisible(isWanted) }
        }
    }

    private suspend fun setInvisible(isInvisible: Boolean) = runCatchingNetwork {
        val reply = client.request(shareOnlineStatus(udid, isOn = !isInvisible)) { it.type == OnlineStatusReply.TYPE }
        if (OnlineStatusReply.read(reply.body).isAccepted) settings.update { it.copy(isInvisibleOnServer = isInvisible) }
        else Log.w("Nova", "the server refused to change the online status")
    }

    /** Whether a person is online, asked again and again as long as someone collects this. */
    fun observe(memberId: String): Flow<Presence?> = flow {
        while (true) {
            client.state.first { it is ConnectionState.Online }
            emit(query(memberId))
            delay(REFRESH_INTERVAL_MS)
        }
    }

    suspend fun setTyping(chat: Chat, isTyping: Boolean) {
        val isAllowed = settings.settings.value.run { sendsTyping && !isInvisible }
        if (!isAllowed || client.state.value !is ConnectionState.Online) return
        val frame = if (chat.memberId != null) typing(udid, chat.memberId, isTyping) else groupTyping(udid, chat.groupId!!, isTyping)
        try {
            client.send(frame)
        } catch (_: IOException) {
            // Not worth telling anyone about.
        }
    }

    private suspend fun query(memberId: String): Presence? = try {
        val sequence = client.nextSequence()
        val frame = client.request(presenceQuery(udid, listOf(memberId), sequence)) {
            it.type == PresenceReply.TYPE && PresenceReply.read(it.body).sequence == sequence
        }
        val reply = PresenceReply.read(frame.body)
        when {
            !reply.isAccepted -> null.also { Log.i("Nova", "the server does not want to tell who is online") }
            reply.people.isNotEmpty() -> reply.people.first()
            // Those who hide themselves may not see others either, which says nothing about the others.
            settings.settings.value.isInvisible -> null
            else -> Presence(memberId, isOnline = false, lastOnlineMs = null)
        }
    } catch (_: IOException) {
        null
    }

    private fun note(typist: Typist, isTyping: Boolean) {
        val now = System.nanoTime()
        typists.update { if (isTyping) it + (typist to now) else it - typist }
        _typing.value = typists.value.keys
        if (isTyping) scope.launch {
            delay(TYPING_TIMEOUT_MS)
            typists.update { if (it[typist] == now) it - typist else it }
            _typing.value = typists.value.keys
        }
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 30_000L
        const val TYPING_TIMEOUT_MS = 8_000L
    }
}
