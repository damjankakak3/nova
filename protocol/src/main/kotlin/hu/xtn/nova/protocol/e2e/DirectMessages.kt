package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.chat.WireContent
import hu.xtn.nova.protocol.crypto.MessageCipher
import hu.xtn.nova.protocol.crypto.Sealed
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.acceptedAt
import hu.xtn.nova.protocol.wire.frame
import hu.xtn.nova.protocol.wire.requireSendable

/** Marks the sequence of an encrypted message. Replies carry it too; [SendReply] removes it. */
internal const val ENCRYPTED_SEQUENCE = 0x80000000L

/** An encrypted direct message, readable by all devices of the recipient and the sender's other ones. */
class OutgoingDirectMessage(
    val frame: Frame,
    val recipientSessions: List<PeerSession>,
    val ownSessions: List<PeerSession>,
) {
    companion object {
        /** The returned sessions replace the given ones and must be stored before the frame is sent. */
        fun encrypt(
            memberId: String,
            sequence: Long,
            content: WireContent,
            sentAtMs: Long,
            timerSeconds: Int,
            recipientSessions: List<PeerSession>,
            ownSessions: List<PeerSession>,
        ): OutgoingDirectMessage {
            require(recipientSessions.isNotEmpty()) { "no session with the recipient" }
            val messageKey = randomBytes(MessageCipher.KEY_SIZE)
            val body = MessageCipher.seal(messageKey, MessageBody.encode(content, sentAtMs))
            val thumbnail =
                if (content.thumbnail.isEmpty()) Sealed.NONE else MessageCipher.seal(messageKey, content.thumbnail)
            val recipients = recipientSessions.map { it.wrap(messageKey) }
            val own = ownSessions.map { it.wrap(messageKey) }
            val frame = frame(302) {
                string(memberId)
                u32(sequence or ENCRYPTED_SEQUENCE)
                u8(content.mediaType)
                u64(content.objectId)
                string(content.downloadId)
                string(content.bucket)
                u8(0) // flags
                keyHeaders(recipients.map { SessionKeyHeader(it.session.id, it.header) })
                keyHeaders(own.map { SessionKeyHeader(it.session.id, it.header) })
                bytes32(body.ciphertext).raw(body.tag)
                bytes(thumbnail.ciphertext).raw(thumbnail.tag)
                u16(1) // encrypted
                u16(0) // regular chat
                u32(timerSeconds.toLong())
                u64(content.extraFlags)
                u64(content.clientMediaType)
                string(content.mediaExtra)
                string(content.messageExtra)
                string("") // business info
            }
            return OutgoingDirectMessage(frame.requireSendable(), recipients.map { it.session }, own.map { it.session })
        }
    }
}

class IncomingDirectMessage(
    val token: Long,
    /** The other member of the chat, also for messages sent from another device of this account. */
    val memberId: String,
    val senderName: String,
    val sessionId: Long,
    val flags: Long,
    val sentAtMs: Long,
    val timerSeconds: Int,
    private val envelope: WireContent,
    private val keyHeader: KeyHeader,
    private val body: Sealed,
    private val thumbnail: Sealed,
) {
    val isFromOwnDevice: Boolean get() = flags and FROM_OWN_DEVICE != 0L

    class Decrypted(val session: PeerSession, val content: WireContent, val sentAtMs: Long)

    fun decrypt(session: PeerSession): Decrypted {
        require(session.id == sessionId)
        val unwrapped = session.unwrap(keyHeader)
        val decoded = MessageBody.decode(MessageCipher.open(unwrapped.messageKey, body), envelope)
        val preview =
            if (thumbnail.ciphertext.isEmpty()) ByteArray(0) else MessageCipher.open(unwrapped.messageKey, thumbnail)
        return Decrypted(unwrapped.session, decoded.content.copy(thumbnail = preview), decoded.sentAtMs)
    }

    companion object {
        const val TYPE = 306
        private const val FROM_OWN_DEVICE = 0x10L

        fun read(body: ByteArray): IncomingDirectMessage = with(ByteReader(body)) {
            skip(20) // udid
            val token = u64()
            skip(4)
            val memberId = string()
            val sessionId = u32()
            val flags = u32()
            val envelope = WireContent(mediaType = u8(), downloadId = string(), bucket = string())
            val senderName = string()
            val sentAtMs = acceptedAt(token, time())
            val keyHeader = KeyHeader.read(this)
            val text = Sealed(bytes(), raw(16))
            val thumbnail = Sealed(bytes(), raw(16))
            u16OrDefault() // chat type
            IncomingDirectMessage(
                token, memberId, senderName, sessionId, flags, sentAtMs,
                timerSeconds = u32OrDefault().toInt(), envelope, keyHeader, text, thumbnail,
            )
        }
    }
}
