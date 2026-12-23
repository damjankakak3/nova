package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** Marks a group as read up to the message [lastToken]. Answered by [GroupReadReply]. */
fun groupRead(udid: ByteArray, groupId: Long, lastToken: Long, sequence: Long): Frame = frame(127) {
    raw(udid)
    u32(sequence)
    u16(0) // direct chats read
    u16(0) // direct chats deleted
    u16(1) // groups read
    u64(lastToken)
    u64(groupId)
    u16(0) // groups deleted
}

class GroupReadReply(val sequence: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 144

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val sequence = u32()
            list(8) { u64() } // tokens
            GroupReadReply(sequence, u8() == READ_ACCEPTED)
        }
    }
}

/** This account read a group on another device. Confirm it with [groupReadElsewhereAck], also if not [isRead]. */
class GroupReadElsewhere(val groupId: Long, val lastToken: Long, internal val flags: Long) {
    val isRead: Boolean get() = flags and READ_FLAG != 0L && lastToken != 0L

    companion object {
        const val TYPE = 138

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val groupId = u64()
            val flags = u32()
            GroupReadElsewhere(groupId, lastToken = u64OrDefault(), flags)
        }
    }
}

fun groupReadElsewhereAck(udid: ByteArray, event: GroupReadElsewhere): Frame = frame(131) {
    raw(udid)
    u64(event.groupId)
    u64(event.lastToken)
    u32(event.flags)
}

/** Asks who has seen a group message. Answered by [SeenByReply]. */
fun seenByQuery(groupId: Long, token: Long, senderMemberId: String, sentMs: Long, sequence: Long): Frame = frame(377) {
    u32(sequence)
    u64(groupId)
    u16(0) // messages without a sender
    u16(1)
    u64(token)
    u64(sentMs / 1000)
    string(senderMemberId)
}

class SeenBy(val memberId: String, val timeMs: Long)

/** [people] is null if the server does not know, for example because the message is too old. */
class SeenByReply(val sequence: Long, val people: List<SeenBy>?) {
    companion object {
        const val TYPE = 378

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val sequence = u32()
            u64() // group
            val isAccepted = u32() == 0L
            val messages = list(14) {
                u64() // token
                val isKnown = u32() == 0L
                list(10) { SeenBy(string(), u64() * 1000) }.takeIf { isKnown }
            }
            SeenByReply(sequence, messages.firstOrNull()?.takeIf { isAccepted })
        }
    }
}
