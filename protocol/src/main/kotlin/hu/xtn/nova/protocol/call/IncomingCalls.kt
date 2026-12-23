package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/**
 * The first sign of a call, sent ahead to wake the device. The [IncomingCall] with the rest usually follows.
 * Confirm it with [preCallAck].
 */
class PreCall(
    val token: Long,
    val caller: CallPeer,
    val partyToken: Long,
    val offer: String?,
    val isGroupCall: Boolean,
) {
    companion object {
        const val TYPE = 100

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val token = u64()
            skip(6 + 20 + 8) // legacy media server, udid, server time
            val caller = CallPeer(stringOrDefault(), u32OrDefault().toInt())
            val partyToken = u64OrDefault()
            val offer = sdp()
            stringOrDefault() // virtual number
            PreCall(token, caller, partyToken, offer, isGroupCall = stringOrDefault().isNotEmpty())
        }
    }
}

/** A call that rings. Confirm it with [incomingCallAck]. */
class IncomingCall(
    val token: Long,
    val caller: CallPeer,
    val callerName: String,
    val partyToken: Long,
    val isVideo: Boolean,
    val offer: String?,
    val iceServers: List<IceServer>,
    val allowsPeerToPeer: Boolean,
    /** Null in a one-to-one call. */
    val group: RingingGroupCall?,
) {
    companion object {
        const val TYPE = 60
        private const val VIDEO = 2

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val token = u64()
            val callerId = string()
            skip(6 + 20 + 8) // legacy media server, udid, server time
            val callerName = stringOrDefault()
            u8OrDefault()
            u64OrDefault() // transferred call
            u16OrDefault()
            val caller = CallPeer(callerId, u32OrDefault().toInt())
            val isVideo = u8OrDefault() == VIDEO
            val partyToken = u64OrDefault()
            val offer = sdp()
            stringOrDefault() // virtual number
            val conferenceId = stringOrDefault()
            val invited = if (hasMore) list(4) { CallMember(string(), string(), CallMember.State.INVITED) } else emptyList()
            val isGroupVideo = u32OrDefault() == 1L
            val groupId = groupIdOf(stringOrDefault())
            u8OrDefault() // kind of relay
            val iceServers = iceServers()
            if (hasMore) bytes() // signature of the offer; it names its own key, so it proves nothing
            stringOrDefault() // description of the offer, the same for every caller
            val allowsPeerToPeer = u8OrDefault(1) != 0
            stringOrDefault() // business
            val members = callMembers().ifEmpty { invited }
            val isGroupCall = conferenceId.isNotEmpty() || members.isNotEmpty()
            IncomingCall(
                token, caller, callerName, partyToken,
                isVideo = if (isGroupCall) isGroupVideo else isVideo,
                offer, iceServers, allowsPeerToPeer,
                group = if (isGroupCall) RingingGroupCall(groupId, members) else null,
            )
        }
    }
}

/** The [groupId] is null if the call was not started from a group. */
class RingingGroupCall(val groupId: Long?, val members: List<CallMember>)

fun preCallAck(call: PreCall, isBusy: Boolean): Frame = ringAck(3, call.token, call.partyToken, call.isGroupCall, isBusy)

fun incomingCallAck(call: IncomingCall, isBusy: Boolean): Frame =
    ringAck(1, call.token, call.partyToken, call.group != null, isBusy)

/** Tells the server that the user declined. Follow it with a [hangUp] with [HangUpReason.CANCELLED]. */
fun declineCall(token: Long, partyToken: Long): Frame = pushAck(1, token, partyToken, isDeclined = true)

private fun ringAck(push: Int, token: Long, partyToken: Long, isGroupCall: Boolean, isBusy: Boolean): Frame =
    pushAck(push, token, partyToken, isDeclined = isBusy, busyWith = if (isBusy) 2 else 0, isGroupCall)

private fun pushAck(
    push: Int,
    token: Long,
    partyToken: Long,
    isDeclined: Boolean = false,
    /** 2 is another Viber call. */
    busyWith: Int = 0,
    isGroupCall: Boolean = false,
    groupCallState: Int = 0,
): Frame = frame(64) {
    u64(token)
    u8(push)
    u8(if (isDeclined) 1 else 0)
    u8(busyWith)
    u8(if (isGroupCall) 1 else 0)
    i32(groupCallState)
    u64(partyToken)
}

/**
 * A call that stopped ringing without being answered here. Arrives by itself while the device is online,
 * to be confirmed with [missedCallAck], and in [MissedCalls] for the time it was not.
 */
class MissedCall(
    val token: Long,
    val callerId: String,
    /** Empty if the server does not tell. */
    val callerName: String,
    val isVideo: Boolean,
    val calledAtSeconds: Long,
    val reason: Reason,
    /** Null for a one-to-one call. */
    val group: MissedGroupCall?,
) {
    /** In the order of the values on the wire. */
    enum class Reason { MISSED, ANSWERED_ELSEWHERE, TRANSFER_CANCELLED }

    companion object {
        const val TYPE = 61
        private const val VIDEO = 2

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val token = u64()
            val callerId = string()
            skip(4 + 20) // number of missed calls, udid
            val callerName = stringOrDefault()
            val isVideo = u8OrDefault() == VIDEO
            stringOrDefault() // virtual number
            val calledAtSeconds = u64OrDefault()
            val group = if (hasMore) MissedGroupCall.read(this) else null
            u8OrDefault() // kind of relay
            MissedCall(token, callerId, callerName, isVideo, calledAtSeconds, reasonOf(u8OrDefault()), group)
        }

        internal fun reasonOf(code: Int) = Reason.entries.getOrElse(code) { Reason.MISSED }
    }
}

class MissedGroupCall(val state: State, val groupId: Long?, val isVideo: Boolean, val memberCount: Int) {
    /** In the order of the values on the wire. An [ONGOING] call can still be joined. */
    enum class State { ONGOING, ENDED, MISSED, ANSWERED_ELSEWHERE }

    companion object {
        /** Null if the fields are there but empty, as they are for a one-to-one call. */
        internal fun read(reader: ByteReader): MissedGroupCall? = with(reader) {
            val state = State.entries.getOrElse(i32()) { State.ENDED }
            val memberCount = list(2) { string() }.size
            val conferenceId = string()
            skip(4) // duration
            val isVideo = u32OrDefault() == 1L
            val groupId = groupIdOf(stringOrDefault())
            if (conferenceId.isEmpty()) null else MissedGroupCall(state, groupId, isVideo, memberCount)
        }
    }
}

fun missedCallAck(call: MissedCall): Frame = pushAck(
    push = 2,
    token = call.token,
    partyToken = 0,
    isGroupCall = call.group != null,
    groupCallState = call.group?.state?.ordinal ?: 0,
)

/** The calls missed while the device was offline. They come again at every login until [missedCallsAck]. */
class MissedCalls(val calls: List<MissedCall>) {
    companion object {
        const val TYPE = 829
        private const val VIDEO = 1

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            MissedCalls(records { missedCall() })
        }

        private fun ByteReader.missedCall(): MissedCall {
            val callerId = string()
            val calledAtSeconds = u64()
            val token = u64()
            skip(2) // flags
            val callerNumber = string()
            val isVideo = u8() == VIDEO
            string() // virtual number
            val reason = MissedCall.reasonOf(u8())
            val group = MissedGroupCall.read(ByteReader(bytes()))
            return MissedCall(token, callerId.ifEmpty { callerNumber }, "", isVideo, calledAtSeconds, reason, group)
        }
    }
}

fun missedCallsAck(udid: ByteArray, missed: MissedCalls): Frame = frame(160) {
    raw(udid)
    list(missed.calls) { u64(it.token) }
    list(missed.calls.filter { it.group != null }.sortedBy { it.token }) { u64(it.token).i32(it.group!!.state.ordinal) }
}
