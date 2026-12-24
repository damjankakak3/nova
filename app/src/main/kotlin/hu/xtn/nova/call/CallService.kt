package hu.xtn.nova.call

import android.content.Context
import android.util.Log
import hu.xtn.nova.account.Account
import hu.xtn.nova.connection.Awake
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.engine.Origin
import hu.xtn.nova.group.GroupService
import hu.xtn.nova.protocol.call.CallAnswerReply
import hu.xtn.nova.protocol.call.CallAnswered
import hu.xtn.nova.protocol.call.CallMember
import hu.xtn.nova.protocol.call.CallPeer
import hu.xtn.nova.protocol.call.CallStatus
import hu.xtn.nova.protocol.call.DialReply
import hu.xtn.nova.protocol.call.GroupCallUpdate
import hu.xtn.nova.protocol.call.HangUpReason
import hu.xtn.nova.protocol.call.IncomingCall
import hu.xtn.nova.protocol.call.IncomingCallSignals
import hu.xtn.nova.protocol.call.MissedCall
import hu.xtn.nova.protocol.call.MissedCalls
import hu.xtn.nova.protocol.call.MissedGroupCall
import hu.xtn.nova.protocol.call.PeerHungUp
import hu.xtn.nova.protocol.call.PreCall
import hu.xtn.nova.protocol.call.callAnsweredAck
import hu.xtn.nova.protocol.call.callSignalsAck
import hu.xtn.nova.protocol.call.declineCall
import hu.xtn.nova.protocol.call.groupCallUpdateAck
import hu.xtn.nova.protocol.call.incomingCallAck
import hu.xtn.nova.protocol.call.missedCallAck
import hu.xtn.nova.protocol.call.peerHungUpAck
import hu.xtn.nova.protocol.call.preCallAck
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A call of a group that others are in. */
data class RunningCall(val token: Long, val isVideo: Boolean, val memberIds: List<String>)

/** Starts and receives calls, one at a time, and records them in their chats. */
class CallService(
    private val context: Context,
    account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val contacts: ContactService,
    private val groups: GroupService,
    private val store: MessageStore,
    settings: SettingsStore,
    private val awake: Awake,
    private val scope: CoroutineScope,
) {
    private val line = CallLine(account, client, settings)
    private val audio = CallAudio(context)
    private val _current = MutableStateFlow<Call?>(null)
    private val _running = MutableStateFlow(emptyMap<Long, RunningCall>())
    private val _missed = MutableSharedFlow<Message>(extraBufferCapacity = 16)

    /** The party of a call that rings; needed to decline it. */
    private var partyToken = 0L
    private val endedTokens: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Held while deciding whether a call rings, which two messages of the server can cause. */
    private val ringing = Mutex()

    /** Signals of calls the server has not announced yet. */
    private val strays = ArrayDeque<IncomingCallSignals>()

    /** Stays for a moment after the end of the call. */
    val current: StateFlow<Call?> = _current.asStateFlow()
    val sound: CallSound get() = audio

    /** By chat. */
    val running: StateFlow<Map<Long, RunningCall>> = _running.asStateFlow()
    val missed: SharedFlow<Message> = _missed.asSharedFlow()

    fun register() {
        client.on(PreCall.TYPE) { onPreCall(PreCall.read(it)) }
        client.on(IncomingCall.TYPE) { body -> ringing.withLock { onIncomingCall(IncomingCall.read(body)) } }
        client.on(MissedCall.TYPE) { body ->
            val call = MissedCall.read(body)
            onMissed(call)
            client.send(missedCallAck(call))
        }
        client.on(MissedCalls.TYPE) { body ->
            val missed = MissedCalls.read(body)
            missed.calls.forEach { onMissed(it) }
            line.acknowledge(missed)
        }
        client.on(DialReply.TYPE) { body ->
            val reply = DialReply.read(body)
            if (reply.status != CallStatus.OK) find(reply.token)?.end(Call.endOf(reply.status), HangUpReason.CANCELLED)
        }
        client.on(CallAnswered.TYPE) { body ->
            val answered = CallAnswered.read(body)
            client.send(callAnsweredAck(answered))
            findDirect(answered.token)?.onAnswered(answered)
        }
        client.on(CallAnswerReply.TYPE) { body -> CallAnswerReply.read(body).let { findDirect(it.token)?.onAnswerReply(it) } }
        client.on(IncomingCallSignals.TYPE) { body ->
            val signals = IncomingCallSignals.read(body)
            client.send(callSignalsAck(signals))
            ringing.withLock {
                val call = findDirect(signals.token)
                if (call != null) call.onSignals(signals) else if (signals.token !in endedTokens) keep(signals)
            }
        }
        client.on(PeerHungUp.TYPE) { body ->
            val hungUp = PeerHungUp.read(body)
            client.send(peerHungUpAck(hungUp.token))
            find(hungUp.token)?.run { end(endOf(this, hungUp.reason)) }
        }
        client.on(GroupCallUpdate.TYPE) { body ->
            val update = GroupCallUpdate.read(body)
            client.send(groupCallUpdateAck(update))
            onMembers(update.token, update.members)
        }
    }

    suspend fun start(chat: Chat, isVideo: Boolean) {
        if (isBusyFor(0)) return
        val groupId = chat.groupId
        val call = when {
            groupId == null -> DirectCall(chat.id, null, CallPeer(chat.memberId!!), isVideo, context, line, scope)
            else -> groupCall(
                chat.id, isVideo,
                running.value[chat.id]?.let { GroupCall.Origin.Running(it.token) }
                    ?: GroupCall.Origin.New(groupId, groups.refresh(groupId).members.map { it.memberId } - line.memberId),
            )
        }
        begin(call)
    }

    private suspend fun groupCall(chatId: Long, isVideo: Boolean, origin: GroupCall.Origin) =
        GroupCall(chatId, origin, isVideo, client.awaitOnline().clientId.toInt(), context, line, scope)

    fun decline() {
        val call = current.value ?: return
        val party = partyToken
        scope.launch {
            runCatching { client.send(declineCall(call.token, party)) }.onFailure { Log.i("Nova", "the server did not hear of a declined call", it) }
            call.decline()
        }
    }

    private suspend fun onPreCall(call: PreCall) {
        client.send(preCallAck(call, isBusy = isBusyFor(call.token)))
        if (call.isGroupCall) return
        findDirect(call.token)?.let { return it.onPreCall(call) }
        // What kind of call it is follows right away. If not, it rings as a voice call.
        scope.launch {
            delay(1_500)
            ringing.withLock {
                if (!canRing(call.token, call.caller)) return@withLock
                partyToken = 0
                ringDirect(call.token, call.caller, isVideo = false).onPreCall(call)
            }
        }
    }

    private suspend fun onIncomingCall(call: IncomingCall) {
        client.send(incomingCallAck(call, isBusy = isBusyFor(call.token)))
        findDirect(call.token)?.let {
            partyToken = call.partyToken
            return it.onIncomingCall(call)
        }
        if (call.callerName.isNotEmpty()) contacts.learn(call.caller.memberId, call.callerName)
        val group = call.group
        if (group == null) {
            if (!canRing(call.token, call.caller)) return
            partyToken = call.partyToken
            return ringDirect(call.token, call.caller, call.isVideo).onIncomingCall(call)
        }
        val chat = chatOf(group.groupId, call.caller.memberId)
        setRunning(chat.id, RunningCall(call.token, call.isVideo, group.members.map { it.memberId }))
        if (!canRing(call.token, call.caller)) return
        partyToken = call.partyToken
        begin(groupCall(chat.id, call.isVideo, GroupCall.Origin.Ringing(call.token, contacts.resolve(call.caller.memberId), group.members.map { it.memberId } - line.memberId)))
    }

    private suspend fun ringDirect(token: Long, caller: CallPeer, isVideo: Boolean): DirectCall {
        val call = DirectCall(chatOf(null, caller.memberId).id, token, caller, isVideo, context, line, scope)
        begin(call)
        strays.filter { it.token == token }.forEach(call::onSignals)
        strays.removeAll { it.token == token }
        return call
    }

    private fun keep(signals: IncomingCallSignals) {
        strays += signals
        if (strays.size > 50) strays.removeFirst()
    }

    private fun begin(call: Call) {
        _current.value = call
        call.start()
        scope.launch { audio.accompany(call) }
        scope.launch { CallNotifications.accompany(context, call, database) }
        scope.launch {
            val last = awake.during(LONGEST_CALL_MS) { call.state.first { it.phase == CallPhase.ENDED } }
            endedTokens += call.token
            record(call, last)
            delay(1_500)
            _current.compareAndSet(call, null)
        }
    }

    private suspend fun record(call: Call, last: CallState) {
        if (last.end == CallEnd.ON_ANOTHER_DEVICE) return
        val chat = database.chats().find(call.chatId) ?: return
        val seconds = last.connectedAt?.let { ((System.currentTimeMillis() - it) / 1000).coerceAtLeast(1) } ?: 0
        val isMissed = call.isIncoming && seconds == 0L && last.end != CallEnd.DECLINED
        val senderId = if (call.isIncoming) (call as? GroupCall)?.callerId ?: chat.memberId else null
        // Only a missed call has a token, as those with one count as unread.
        val origin = Origin(call.token.takeIf { isMissed }, senderId, System.currentTimeMillis())
        val message = store.addCall(chat, MessageContent.Call(call.isVideo, seconds, call.isGroup), origin)
        if (isMissed && message != null) _missed.emit(message)
    }

    private suspend fun onMissed(missed: MissedCall) {
        val group = missed.group
        val chat = chatOf(group?.groupId, missed.callerId)
        find(missed.token)?.let {
            if (it.state.value.phase == CallPhase.RINGING) {
                it.end(if (missed.reason == MissedCall.Reason.ANSWERED_ELSEWHERE) CallEnd.ON_ANOTHER_DEVICE else CallEnd.NO_ANSWER)
            }
            return
        }
        when (group?.state) {
            MissedGroupCall.State.ONGOING -> setRunning(chat.id, RunningCall(missed.token, group.isVideo, emptyList()))
            MissedGroupCall.State.ENDED -> setRunning(chat.id, null)
            else -> Unit
        }
        if (missed.reason != MissedCall.Reason.MISSED || missed.token in endedTokens) return
        if (group != null && group.state != MissedGroupCall.State.MISSED) return
        val senderId = contacts.resolve(missed.callerId)
        if (isBlocked(senderId)) return
        val content = MessageContent.Call(missed.isVideo || group?.isVideo == true, 0, isGroup = group != null)
        store.addCall(chat, content, Origin(missed.token, senderId, missed.calledAtMs))?.let { _missed.emit(it) }
    }

    private fun onMembers(token: Long, members: List<CallMember>) {
        val (chatId, call) = running.value.entries.find { it.value.token == token } ?: return
        val present = members.filter { it.state == CallMember.State.IN_CALL }.map { it.memberId }
        setRunning(chatId, if (present.isEmpty()) null else call.copy(memberIds = present))
    }

    /** Finds out which of the group calls known from before are still running. */
    suspend fun refreshRunning() {
        val tokens = running.value.values.map { it.token }
        if (tokens.isEmpty()) return
        val statuses = try {
            line.groupStatuses(tokens)
        } catch (failure: IOException) {
            return Unit.also { Log.i("Nova", "the group calls cannot be checked", failure) }
        }
        for (status in statuses) {
            val chatId = running.value.entries.find { it.value.token == status.token }?.key ?: continue
            if (!status.isRunning) setRunning(chatId, null) else status.members?.let { onMembers(status.token, it) }
        }
    }

    private fun setRunning(chatId: Long, call: RunningCall?) = _running.update { if (call == null) it - chatId else it + (chatId to call) }

    private suspend fun chatOf(groupId: Long?, callerId: String): Chat =
        groupId?.let { database.chats().findGroup(it) } ?: database.chats().direct(contacts.resolve(callerId))

    private fun find(token: Long): Call? = current.value?.takeIf { it.token == token && it.state.value.phase != CallPhase.ENDED }

    private fun findDirect(token: Long) = find(token) as? DirectCall

    private fun isBusyFor(token: Long) = current.value.let { it != null && it.token != token && it.state.value.phase != CallPhase.ENDED }

    private suspend fun canRing(token: Long, caller: CallPeer) =
        token !in endedTokens && find(token) == null && !isBusyFor(token) &&
            !isBlocked(contacts.resolve(caller.memberId)) &&
            client.state.value is ConnectionState.Online

    private suspend fun isBlocked(memberId: String) = database.contacts().find(memberId)?.isBlocked == true

    private fun endOf(call: Call, reason: HangUpReason) = when (reason) {
        HangUpReason.ANSWERED_ELSEWHERE, HangUpReason.TRANSFERRED -> CallEnd.ON_ANOTHER_DEVICE
        HangUpReason.TIMEOUT -> CallEnd.NO_ANSWER
        HangUpReason.ERROR -> CallEnd.FAILED
        HangUpReason.HUNG_UP, HangUpReason.PEER_HUNG_UP, HangUpReason.CANCELLED ->
            if (call.state.value.phase == CallPhase.CALLING) CallEnd.DECLINED else CallEnd.HUNG_UP
    }

    private companion object {
        const val LONGEST_CALL_MS = 12 * 60 * 60_000L
    }
}
