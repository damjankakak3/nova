package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** Marks a group as read up to the message [lastToken] and tells the [senders]. Answered by [GroupReadReply]. */
fun groupRead(udid: ByteArray, groupId: Long, lastToken: Long, senders: Collection<String>, hasTimer: Boolean, sequence: Long): Frame = frame(129) {
    raw(udid)
    u64(groupId)
    u32(READ_BY_SELF)
    u64(lastToken)
    u32(0) // position in a community
    list(senders.toSortedSet()) { string(it) }
    timerState(hasTimer)
    u32(sequence)
}

class GroupReadReply(val lastToken: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 130

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(28) // udid and group id
            val isAccepted = u8() <= READ_ACCEPTED
            GroupReadReply(lastToken = u64(), isAccepted)
        }
    }
}

/**
 * A group was read up to [lastToken], by the others or by this account on another device.
 * Confirm it with [groupReadEventAck] in any case.
 */
class GroupReadEvent(val groupId: Long, val lastToken: Long, internal val flags: Long) {
    val isReadBySelf: Boolean get() = isReadBySelf(flags)
    val isReadByOthers: Boolean get() = isReadByOthers(flags)

    companion object {
        const val TYPE = 138

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val groupId = u64()
            val flags = u32()
            GroupReadEvent(groupId, lastToken = u64OrDefault(), flags)
        }
    }
}

fun groupReadEventAck(udid: ByteArray, event: GroupReadEvent): Frame = frame(131) {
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
                list(10) { SeenBy(string(), time()) }.takeIf { isKnown }
            }
            SeenByReply(sequence, messages.firstOrNull()?.takeIf { isAccepted })
        }
    }
}
