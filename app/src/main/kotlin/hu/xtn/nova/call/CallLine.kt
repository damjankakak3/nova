package hu.xtn.nova.call

import hu.xtn.nova.account.Account
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.protocol.call.*
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.wire.Frame
import java.io.IOException

/** What the calls ask from the server. */
class CallLine(private val account: Account, private val client: ViberClient, private val settings: SettingsStore) {
    private val udid = account.credentials.udid
    private val identity get() = account.keys.identity
    val memberId: String get() = account.memberId
    val hidesAddress: Boolean get() = settings.settings.value.hidesAddressInCalls

    suspend fun send(frame: (sequence: Long) -> Frame) = client.send(frame(client.nextSequence()))

    suspend fun create(memberId: String, offer: String, isVideo: Boolean): CallCreated =
        ask(CallCreated.TYPE, CallCreated::read, CallCreated::sequence) { createCall(it, memberId, offer, isVideo, identity) }

    suspend fun createGroup(groupId: Long, memberIds: List<String>, isVideo: Boolean): GroupCallCreated =
        ask(GroupCallCreated.TYPE, GroupCallCreated::read, GroupCallCreated::sequence) { createGroupCall(it, groupId, memberIds, isVideo) }

    suspend fun joinGroup(token: Long, offer: String): GroupCallJoined =
        ask(GroupCallJoined.TYPE, GroupCallJoined::read, GroupCallJoined::sequence) { joinGroupCall(it, token, offer) }

    suspend fun invite(token: Long, memberIds: List<String>, isVideo: Boolean): GroupCallInviteReply =
        ask(GroupCallInviteReply.TYPE, GroupCallInviteReply::read, GroupCallInviteReply::sequence) { inviteToGroupCall(it, token, memberIds, isVideo) }

    suspend fun groupStatuses(tokens: List<Long>): List<GroupCallStatus> =
        ask(GroupCallStatuses.TYPE, GroupCallStatuses::read, GroupCallStatuses::sequence) { groupCallStatusQuery(it, tokens) }.calls

    /** Relays need credentials that only the server can give. An empty list if it does not. */
    suspend fun iceServers(token: Long): List<IceServer> = try {
        val reply = client.request(iceServersQuery(client.nextSequence(), token), timeoutMs = 5_000) {
            it.type == IceServersReply.TYPE && IceServersReply.read(it.body).token == token
        }
        IceServersReply.read(reply.body).iceServers
    } catch (_: IOException) {
        emptyList()
    }

    suspend fun signal(token: Long, to: CallPeer, key: CallKey, signals: List<CallSignal>) =
        send { sendCallSignals(it, token, to, signals, key, identity) }

    suspend fun hangUp(token: Long, reason: HangUpReason, clientId: Int = 0) = send { hangUp(it, udid, token, reason, clientId) }

    suspend fun acknowledge(missed: MissedCalls) = client.send(missedCallsAck(udid, missed))

    private suspend fun <T> ask(type: Int, read: (ByteArray) -> T, sequenceOf: (T) -> Long, request: (sequence: Long) -> Frame): T {
        val sequence = client.nextSequence()
        return read(client.request(request(sequence)) { it.type == type && sequenceOf(read(it.body)) == sequence }.body)
    }
}
