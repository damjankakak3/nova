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

/** What is encrypted with a group's key is bound to the sender's connection by its client id. */
internal fun nonce(clientId: Long, iv: Long) = (clientId shl 32) or iv

/** An encrypted group message. [key] must be stored before the frame is sent. */
class OutgoingGroupMessage(val frame: Frame, val key: GroupKey) {
    companion object {
        fun encrypt(
            groupId: Long,
            sequence: Long,
            content: WireContent,
            sentAtMs: Long,
            timerSeconds: Int,
            clientId: Long,
            key: GroupKey,
        ): OutgoingGroupMessage {
            val iv = ByteReader(randomBytes(4)).u32()
            val step = key.advance()
            val body = MessageCipher.seal(step.messageKey, MessageBody.encode(content, sentAtMs), nonce(clientId, iv))
            // The thumbnail uses up the next step.
            val thumbnailStep = if (content.thumbnail.isEmpty()) null else step.next.advance()
            val thumbnail =
                thumbnailStep?.let { MessageCipher.seal(it.messageKey, content.thumbnail, nonce(clientId, iv)) } ?: Sealed.NONE
            val frame = frame(311) {
                u64(groupId)
                u32(sequence or ENCRYPTED_SEQUENCE)
                u8(content.mediaType)
                u64(content.objectId)
                string(content.downloadId)
                string(content.bucket)
                u32(0) // flags
                u32(content.text.codePointCount(0, content.text.length).toLong())
                u32(2) // size of the unencrypted thumbnail field, which is always empty
                u32(content.thumbnail.size + 2L)
                u64(sentAtMs)
                u32(iv)
                u32(step.count)
                bytes32(body.ciphertext).raw(body.tag)
                bytes(thumbnail.ciphertext).raw(thumbnail.tag)
                u16(0) // regular chat
                u32(timerSeconds.toLong())
                u64(content.extraFlags)
                u64(content.clientMediaType)
                string(content.mediaExtra)
                string(content.repliedMemberId)
                list(content.mentionedMemberIds) { string(it) }
                string(content.messageExtra)
            }
            return OutgoingGroupMessage(frame.requireSendable(), thumbnailStep?.next ?: step.next)
        }
    }
}

class IncomingGroupMessage(
    val groupId: Long,
    val token: Long,
    val senderId: String,
    val senderName: String,
    val sentAtMs: Long,
    val flags: Long,
    val timerSeconds: Int,
    private val clientId: Long,
    private val iv: Long,
    private val count: Long,
    private val envelope: WireContent,
    private val body: Sealed,
    private val thumbnail: Sealed,
) {
    val isFromOwnDevice: Boolean get() = flags and 0x10L != 0L

    class Decrypted(val key: GroupKey, val content: WireContent, val sentAtMs: Long)

    fun decrypt(key: GroupKey): Decrypted {
        val nonce = nonce(clientId, iv)
        val (afterBody, plaintext) = key.open(count) { MessageCipher.open(it, body, nonce) }
        val decoded = MessageBody.decode(plaintext, envelope)
        if (thumbnail.ciphertext.isEmpty()) return Decrypted(afterBody, decoded.content, decoded.sentAtMs)
        val (afterThumbnail, preview) = afterBody.open(count + 1) { MessageCipher.open(it, thumbnail, nonce) }
        return Decrypted(afterThumbnail, decoded.content.copy(thumbnail = preview), decoded.sentAtMs)
    }

    /** Tells the server that this message could not be read because the group's key is missing. */
    fun undecryptableAck(): Frame = messageReceivedAck(
        token,
        decryptionStatus = ((flags.toInt() and 0x10) shl 11) or 0x4006,
        decryptionInfo = "group_ratchet_missing",
    )

    companion object {
        const val TYPE = 312

        fun read(body: ByteArray): IncomingGroupMessage = with(ByteReader(body)) {
            val clientId = u32()
            val senderId = string()
            skip(4) // sender's sequence
            val token = u64()
            val groupId = u64()
            val sentAtMs = acceptedAt(token, time())
            val envelope = WireContent(mediaType = u8(), downloadId = string(), bucket = string())
            val senderName = string()
            skip(8) // server time
            val flags = u32()
            val iv = u32()
            val count = u32()
            val text = Sealed(bytes32(), raw(16))
            val thumbnail = Sealed(bytes(), raw(16))
            u16OrDefault() // chat type
            IncomingGroupMessage(
                groupId, token, senderId, senderName, sentAtMs, flags, timerSeconds = u32OrDefault().toInt(),
                clientId, iv, count, envelope, text, thumbnail,
            )
        }
    }
}
