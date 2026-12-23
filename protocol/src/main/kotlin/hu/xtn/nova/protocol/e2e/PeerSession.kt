package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.crypto.salsa20
import hu.xtn.nova.protocol.crypto.sha256
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
import hu.xtn.nova.protocol.wire.buildBytes

/** Wraps a message key for one session: which epoch and counter it belongs to, and the sender's ratchet key. */
class KeyHeader(val epoch: Long, val counter: Long, val ratchetKey: ByteArray, val wrappedKey: ByteArray) {
    fun write(writer: ByteWriter) {
        writer.u32(epoch).u32(counter).raw(ratchetKey).raw(wrappedKey)
    }

    companion object {
        fun read(reader: ByteReader) = KeyHeader(reader.u32(), reader.u32(), reader.raw(32), reader.raw(16))
    }
}

/** A [KeyHeader] addressed to the session with that id. */
class SessionKeyHeader(val sessionId: Long, val header: KeyHeader)

internal fun ByteWriter.keyHeaders(headers: List<SessionKeyHeader>) = list(headers.sortedBy { it.sessionId }) {
    u32(it.sessionId)
    it.header.write(this)
}

/**
 * This device's end of an encrypted session with one device of a peer (a double ratchet with whole epochs:
 * the side whose turn it is picks a new ratchet key, and both sides derive the epoch's secret from it).
 *
 * Immutable. Sending and receiving return the next state, which must be stored before the message is
 * sent or acknowledged.
 */
class PeerSession private constructor(
    val id: Long,
    private val initiator: Boolean,
    private val epoch: Long,
    private val counter: Long,
    private val root: ByteArray,
    private val ratchet: KeyPair,
    private val secret: ByteArray,
    private val peerRatchetKey: ByteArray,
    /** Still needed for messages the peer sent before it learned of the current epoch. */
    private val previousSecret: ByteArray?,
) {
    class Wrapped(val session: PeerSession, val header: KeyHeader)
    class Unwrapped(val session: PeerSession, val messageKey: ByteArray)
    class Started(val session: PeerSession, val start: SessionStart)

    /** Encrypts [messageKey] so that only the other end of this session can read it. */
    fun wrap(messageKey: ByteArray): Wrapped {
        val current = if (isOurTurn) startEpoch() else this
        val wrapped = salsa20(directionKey(current.secret, sending = true), current.counter, messageKey)
        val header = KeyHeader(current.epoch, current.counter, current.ratchet.public, wrapped)
        return Wrapped(current.copy(counter = current.counter + 1), header)
    }

    fun unwrap(header: KeyHeader): Unwrapped {
        val next = if (header.epoch == epoch + 1) followPeer(header.ratchetKey) else this
        val secret = when (header.epoch) {
            next.epoch -> next.secret
            next.epoch - 1 -> next.previousSecret
            else -> null
        } ?: throw DecryptionFailed("epoch ${header.epoch} is not available at epoch $epoch")
        return Unwrapped(next, salsa20(directionKey(secret, sending = false), header.counter, header.wrappedKey))
    }

    /** Odd epochs belong to the initiator, even ones to the responder. */
    private val isOurTurn: Boolean get() = (epoch % 2 == 1L) != initiator

    private fun startEpoch(): PeerSession {
        val fresh = KeyPair.generate()
        val step = advance(root, fresh.agree(peerRatchetKey))
        return copy(epoch = epoch + 1, counter = 0, root = step.root, ratchet = fresh, secret = step.secret, previousSecret = secret)
    }

    private fun followPeer(peerKey: ByteArray): PeerSession {
        if (isOurTurn) throw DecryptionFailed("the peer cannot start epoch ${epoch + 1}")
        val step = advance(root, ratchet.agree(peerKey))
        return copy(epoch = epoch + 1, root = step.root, secret = step.secret, peerRatchetKey = peerKey, previousSecret = secret)
    }

    private fun directionKey(secret: ByteArray, sending: Boolean) =
        hmacSha256(secret, if (sending == initiator) "encA" else "encB")

    private fun copy(
        epoch: Long = this.epoch,
        counter: Long = this.counter,
        root: ByteArray = this.root,
        ratchet: KeyPair = this.ratchet,
        secret: ByteArray = this.secret,
        peerRatchetKey: ByteArray = this.peerRatchetKey,
        previousSecret: ByteArray? = this.previousSecret,
    ) = PeerSession(id, initiator, epoch, counter, root, ratchet, secret, peerRatchetKey, previousSecret)

    fun encode(): ByteArray = buildBytes {
        u32(id).u8(if (initiator) 1 else 0).u32(epoch).u32(counter)
        raw(root).raw(ratchet.private).raw(secret).raw(peerRatchetKey)
        previousSecret?.let(::raw)
    }

    private class RootStep(val root: ByteArray, val secret: ByteArray)

    companion object {
        fun decode(bytes: ByteArray): PeerSession = with(ByteReader(bytes)) {
            PeerSession(
                id = u32(), initiator = u8() == 1, epoch = u32(), counter = u32(),
                root = raw(32), ratchet = KeyPair(raw(32)), secret = raw(32), peerRatchetKey = raw(32),
                previousSecret = if (hasMore) raw(32) else null,
            )
        }

        /** Starts a session with a peer's device from the pre-key the server handed out for it. */
        fun initiate(identity: KeyPair, peerIdentityKey: ByteArray, offer: PreKeyOffer): Started {
            val ephemeral = KeyPair.generate()
            val ratchet = KeyPair.generate()
            val root = sha256(
                identity.agree(offer.preKey), ephemeral.agree(peerIdentityKey), ephemeral.agree(offer.preKey),
            )
            val step = advance(root, ratchet.agree(offer.ratchetKey))
            val session = PeerSession(
                offer.sessionId, initiator = true, epoch = 1, counter = 0,
                step.root, ratchet, step.secret, offer.ratchetKey, previousSecret = null,
            )
            return Started(session, SessionStart(offer.sessionId, offer.preKey, ephemeral.public, ratchet.public))
        }

        /** Takes up a session a peer started with one of this device's pre-keys. */
        fun accept(identity: KeyPair, preKey: PreKey, peerIdentityKey: ByteArray, start: SessionStart): PeerSession {
            val root = sha256(
                preKey.key.agree(peerIdentityKey), identity.agree(start.ephemeralKey), preKey.key.agree(start.ephemeralKey),
            )
            val step = advance(root, preKey.ratchet.agree(start.ratchetKey))
            return PeerSession(
                start.sessionId, initiator = false, epoch = 1, counter = 0,
                step.root, preKey.ratchet, step.secret, start.ratchetKey, previousSecret = null,
            )
        }

        private fun advance(root: ByteArray, shared: ByteArray): RootStep {
            val chain = hmacSha256(root, shared)
            return RootStep(root = hmacSha256(chain, "root"), secret = hmacSha256(chain, "mesg"))
        }
    }
}
