package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MAX_BODY_SIZE
import hu.xtn.nova.protocol.wire.frame
import hu.xtn.nova.protocol.wire.requireSendable

/** The server is running low on this device's pre-keys and asks for more. */
class PreKeyStockRequest(val token: Long, val count: Int) {
    companion object {
        const val TYPE = 319

        /** What fits in one [preKeyStock] message. */
        private const val MAX_COUNT = (MAX_BODY_SIZE - 12) / 64

        fun read(body: ByteArray) = with(ByteReader(body)) {
            PreKeyStockRequest(u64(), u32().coerceAtMost(MAX_COUNT.toLong()).toInt())
        }
    }
}

/** Uploads public pre-keys. Their private halves must already be stored. */
fun preKeyStock(token: Long, preKeys: List<PreKey>): Frame = frame(301) {
    u64(token)
    list32(preKeys) { raw(it.key.public).raw(it.ratchet.public) }
}.requireSendable()

/** Asks which of [memberId]'s devices this device has no session with yet. */
fun peerKeysQuery(memberId: String, knownSessionIds: List<Long>): Frame = frame(320) {
    string(memberId)
    list(knownSessionIds.sorted()) { u32(it) }
}

/** A one-time key pair of a peer's device, and the id the session started with it will have. */
class PreKeyOffer(val sessionId: Long, val preKey: ByteArray, val ratchetKey: ByteArray)

class PeerKeys(
    val status: Int,
    val memberId: String,
    val identityKey: ByteArray,
    /** Devices without a session. */
    val offers: List<PreKeyOffer>,
    /** Sessions of devices that no longer exist. */
    val removedSessionIds: List<Long>,
) {
    val isFound: Boolean get() = status == 0

    companion object {
        const val TYPE = 321

        fun read(body: ByteArray) = with(ByteReader(body)) {
            PeerKeys(
                status = u8(),
                memberId = string(),
                identityKey = raw(32),
                offers = list(68) { PreKeyOffer(u32(), raw(32), raw(32)) },
                removedSessionIds = list(4) { u32() },
            )
        }
    }
}

/** The public values from which the other end derives the same session. */
class SessionStart(val sessionId: Long, val preKey: ByteArray, val ephemeralKey: ByteArray, val ratchetKey: ByteArray) {
    internal fun write(writer: ByteWriter) {
        writer.u32(sessionId).raw(preKey).raw(ephemeralKey).raw(ratchetKey)
    }
}

fun startSessions(memberId: String, sequence: Long, identityKey: ByteArray, starts: List<SessionStart>): Frame =
    frame(303) {
        string(memberId)
        u32(sequence)
        raw(identityKey)
        list32(starts) { it.write(this) }
    }.requireSendable()

class SessionsStarted(
    val sequence: Long,
    val status: Long,
    /** Lower than those of all messages sent in the new sessions. */
    val token: Long,
) {
    val isAccepted: Boolean get() = status == 0L

    companion object {
        const val TYPE = 323

        fun read(body: ByteArray) = with(ByteReader(body)) { SessionsStarted(u32(), u32(), u64OrDefault()) }
    }
}

/** A peer's device started a session with this one. Must be answered with [incomingSessionAck]. */
class IncomingSession(val token: Long, val memberId: String, val identityKey: ByteArray, val start: SessionStart) {
    companion object {
        const val TYPE = 305

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val token = u64()
            val memberId = string()
            val sessionId = u32()
            val identityKey = raw(32)
            IncomingSession(token, memberId, identityKey, SessionStart(sessionId, raw(32), raw(32), raw(32)))
        }
    }
}

fun incomingSessionAck(token: Long, accepted: Boolean): Frame = frame(324) {
    u64(token)
    u32(if (accepted) 0 else 1)
}
