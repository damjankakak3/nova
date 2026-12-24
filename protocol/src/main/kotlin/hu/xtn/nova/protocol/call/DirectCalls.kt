package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/**
 * Calls a member. The [offer] must have the microphone, the camera and the screen as its sections 0, 1 and 2,
 * also in a voice call. The answer is a [CallCreated].
 */
fun createCall(sequence: Long, memberId: String, offer: String, isVideo: Boolean, identity: KeyPair): Frame = frame(800) {
    u32(sequence)
    string(memberId)
    bytes(compressSdp(offer))
    u8(if (isVideo) 1 else 0)
    u8(1).u8(1) // any device may take part, on both ends
    bytes(signOffer(offer, identity))
    string(offerDescription)
    u64(0) // no earlier call to continue
    i32(0) // any relay region
    u16(1).u8(0) // not a business call
    u8(if (isVideo) 5 else 0)
}

class CallCreated(
    val sequence: Long,
    val status: CallStatus,
    val token: Long,
    /** If false, only relayed connections are allowed, so that the peer does not learn this device's address. */
    val allowsPeerToPeer: Boolean,
    val iceServers: List<IceServer>,
) {
    companion object {
        const val TYPE = 801
        private const val LEGACY_FLOW = 1

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val status = status(
                CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT, CallStatus.FAILED, CallStatus.FORBIDDEN,
                CallStatus.BUSY, CallStatus.UNREACHABLE,
            )
            val sequence = u32()
            val token = u64()
            val allowsPeerToPeer = u8() != 0
            val flow = i32() // the legacy one has its own media protocol instead of WebRTC
            CallCreated(sequence, if (flow == LEGACY_FLOW) CallStatus.FAILED else status, token, allowsPeerToPeer, iceServers())
        }
    }
}

/** News about the callee's devices while they ring. [CallStatus.OK] means that the call goes on. */
class DialReply(val token: Long, val status: CallStatus) {
    companion object {
        const val TYPE = 46
        private const val BLOCKED = 4

        fun read(body: ByteArray) = with(ByteReader(body)) {
            string() // callee
            val token = u64()
            skip(10) // legacy media servers
            val status = u8()
            u16OrDefault()
            val isBlocked = u16OrDefault() == BLOCKED
            DialReply(token, if (isBlocked) CallStatus.FORBIDDEN else status(status))
        }

        private fun status(code: Int) = when (code) {
            0, 4 -> CallStatus.OK
            1, 2, 11 -> CallStatus.BUSY
            3 -> CallStatus.TIMEOUT
            5 -> CallStatus.DECLINED
            8, 9, 12, 14 -> CallStatus.UNREACHABLE
            else -> CallStatus.FAILED
        }
    }
}

/** Confirms [sendCallSignals], which needs no reaction. */
object CallSignalsReply {
    const val TYPE = 803
}

/** Sends [signals] to the other end of a call. Answered by [CallSignalsReply]. */
fun sendCallSignals(
    sequence: Long,
    token: Long,
    to: CallPeer,
    signals: List<CallSignal>,
    key: CallKey,
    identity: KeyPair,
): Frame = frame(802) {
    string(to.memberId)
    i32(to.clientId)
    u64(token)
    u32(sequence)
    string("") // the signals, if they were not encrypted
    bytes(key.seal(encodeSignals(signals), identity))
}

/** Confirm it with [callSignalsAck], also if the call is over or the key is not known yet. */
class IncomingCallSignals(
    val from: CallPeer,
    val token: Long,
    val messageToken: Long,
    private val plain: String,
    private val sealed: ByteArray,
) {
    /**
     * Null if [key] is missing or wrong. Signals can overtake the offer, and with it the key of the call;
     * keep them until it arrives.
     */
    fun open(key: CallKey?): List<CallSignal>? =
        (plain.ifEmpty { null } ?: key?.open(sealed))?.let(::decodeSignals)

    companion object {
        const val TYPE = 804

        fun read(body: ByteArray) = with(ByteReader(body)) {
            IncomingCallSignals(CallPeer(string(), i32()), u64(), u64(), string(), bytes())
        }
    }
}

fun callSignalsAck(signals: IncomingCallSignals): Frame = frame(805) { u64(signals.token).u64(signals.messageToken) }

/** Takes an incoming call. Without [answer] if the offer has not arrived yet; it then follows as a signal. */
fun answerCall(sequence: Long, token: Long, answer: String?): Frame = frame(806) {
    u32(sequence)
    u64(token)
    if (answer != null) bytes(compressSdp(answer))
}

class CallAnswerReply(val token: Long, val status: CallStatus) {
    companion object {
        const val TYPE = 807

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(4) // sequence
            val token = u64()
            skip(8) // message token
            CallAnswerReply(token, status(CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT, CallStatus.ON_ANOTHER_DEVICE))
        }
    }
}

/** The callee took the call on the device [by]. Confirm it with [callAnsweredAck]. */
class CallAnswered(val by: CallPeer, val token: Long, val messageToken: Long, val answer: String?) {
    companion object {
        const val TYPE = 809

        fun read(body: ByteArray) = with(ByteReader(body)) { CallAnswered(CallPeer(string(), i32()), u64(), u64(), sdp()) }
    }
}

fun callAnsweredAck(answered: CallAnswered): Frame = frame(810) { u64(answered.token).u64(answered.messageToken) }

/** Asks for relay servers with fresh credentials. */
fun iceServersQuery(sequence: Long, token: Long): Frame = frame(811) { u64(token).u32(sequence) }

class IceServersReply(val token: Long, val status: CallStatus, val iceServers: List<IceServer>) {
    companion object {
        const val TYPE = 812

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val token = u64()
            skip(4) // sequence
            IceServersReply(token, status(CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT), iceServers())
        }
    }
}

/** Confirms [hangUp], which needs no reaction. */
object HangUpReply {
    const val TYPE = 72
}

/** Ends, leaves, cancels or declines a call of either kind. Answered by [HangUpReply]. [clientId] is the peer's device, or 0 in a group call. */
fun hangUp(sequence: Long, udid: ByteArray, token: Long, reason: HangUpReason, clientId: Int = 0): Frame = frame(71) {
    raw(udid)
    i32(clientId)
    u64(token)
    u16(reason.ordinal)
    u32(sequence)
}

/** The other end, or another device of this account, ended the call. Confirm it with [peerHungUpAck]. */
class PeerHungUp(val token: Long, val reason: HangUpReason) {
    companion object {
        const val TYPE = 854

        fun read(body: ByteArray) = with(ByteReader(body)) { PeerHungUp(u64(), hangUpReason()) }
    }
}

fun peerHungUpAck(token: Long): Frame = frame(855) { u64(token) }
