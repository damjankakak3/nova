package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** A message of this account reached the other person, or was read by them. */
class DeliveryReceipt(
    val token: Long,
    val timeMs: Long,
    val isRead: Boolean,
    /** Whether the server waits for a [deliveryReceiptAck]. */
    val needsAck: Boolean,
) {
    companion object {
        const val TYPE = 85
        private const val READ = 64L
        private const val NO_ACK = 512L

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val token = u64()
            val timeMs = u64() * 1000
            u32OrDefault() // sequence of the message
            val flags = u32OrDefault()
            DeliveryReceipt(token, timeMs, isRead = flags and READ != 0L, needsAck = flags and NO_ACK == 0L)
        }
    }
}

fun deliveryReceiptAck(token: Long): Frame = frame(86) { u64(token) }

/** Marks a direct chat as read up to the message [lastToken]. Answered by [ChatReadReply]. */
fun chatRead(udid: ByteArray, memberId: String, lastToken: Long): Frame = frame(163) {
    raw(udid)
    string(memberId)
    u64(lastToken)
    u32(READ_FLAG)
}

class ChatReadReply(val memberId: String, val lastToken: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 164

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            ChatReadReply(string(), u64(), u8() == READ_ACCEPTED)
        }
    }
}

/** This account read a direct chat on another device. Confirm it with [chatReadElsewhereAck], also if not [isRead]. */
class ChatReadElsewhere(val memberId: String, val lastToken: Long, internal val flags: Long) {
    val isRead: Boolean get() = flags and READ_FLAG != 0L

    companion object {
        const val TYPE = 166

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            ChatReadElsewhere(string(), u64(), u32())
        }
    }
}

fun chatReadElsewhereAck(udid: ByteArray, event: ChatReadElsewhere): Frame = frame(165) {
    raw(udid)
    string(event.memberId)
    u64(event.lastToken)
    u32(event.flags)
}

internal const val READ_FLAG = 1L
internal const val READ_ACCEPTED = 1
