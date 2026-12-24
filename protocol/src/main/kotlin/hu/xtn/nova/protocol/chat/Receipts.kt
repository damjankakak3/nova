package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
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
            val timeMs = time()
            u32OrDefault() // sequence of the message
            val flags = u32OrDefault()
            DeliveryReceipt(token, timeMs, isRead = flags and READ != 0L, needsAck = flags and NO_ACK == 0L)
        }
    }
}

fun deliveryReceiptAck(token: Long): Frame = frame(86) { u64(token) }

/**
 * Marks a direct chat as read up to the message [lastToken]. The sender hears of it, unless one of the two has turned
 * read receipts off. Answered by [ChatReadReply].
 */
fun chatRead(udid: ByteArray, memberId: String, lastToken: Long, hasTimer: Boolean, sequence: Long): Frame = frame(163) {
    raw(udid)
    string(memberId)
    u64(lastToken)
    u32(READ_BY_SELF)
    u16(0) // an ordinary chat, not a secret one
    timerState(hasTimer)
    u32(sequence)
    u32(1) // the main chat list
    u32(1) // read in the open chat
}

class ChatReadReply(val lastToken: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 164

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            string() // member id
            ChatReadReply(u64(), u8() <= READ_ACCEPTED)
        }
    }
}

/**
 * A direct chat was read up to [lastToken], by the other person or by this account on another device.
 * Confirm it with [chatReadEventAck] in any case.
 */
class ChatReadEvent(val memberId: String, val lastToken: Long, internal val flags: Long) {
    val isReadBySelf: Boolean get() = isReadBySelf(flags)
    val isReadByOthers: Boolean get() = isReadByOthers(flags)

    companion object {
        const val TYPE = 166

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            ChatReadEvent(string(), u64(), u32())
        }
    }
}

fun chatReadEventAck(udid: ByteArray, event: ChatReadEvent): Frame = frame(165) {
    raw(udid)
    string(event.memberId)
    u64(event.lastToken)
    u32(event.flags)
}

/** Turns read receipts on or off for the whole account, in both directions. Answered by [ReadReceiptsReply]. */
fun setReadReceipts(udid: ByteArray, isOn: Boolean): Frame = frame(189) {
    raw(udid)
    u8(if (isOn) 1 else 0)
}

class ReadReceiptsReply(val isAccepted: Boolean) {
    companion object {
        const val TYPE = 190

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(21) // udid and the setting
            ReadReceiptsReply(u8() == 1)
        }
    }
}

internal const val READ_BY_SELF = 1L
private const val READ_BY_OTHERS = 4L
private const val READ_BY_EVERYONE = 16L

/** Both 0 and 1 mean that the server has taken note. */
internal const val READ_ACCEPTED = 1

/** The flags are not combined with each other. */
internal fun isReadBySelf(flags: Long) = flags == READ_BY_SELF || flags == READ_BY_EVERYONE
internal fun isReadByOthers(flags: Long) = flags == READ_BY_OTHERS || flags == READ_BY_EVERYONE

/** Lets the sender's app start the timer of disappearing messages. */
internal fun ByteWriter.timerState(hasTimer: Boolean) {
    u8(if (hasTimer) 1 else 0)
    u32(if (hasTimer) 1 else 2) // which messages were read, those with a timer or those without
}
