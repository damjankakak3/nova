package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** Tells [memberId] that this account started or stopped typing. Repeat it every few seconds while typing goes on. */
fun typing(udid: ByteArray, memberId: String, isTyping: Boolean): Frame = frame(42) {
    raw(udid)
    string(memberId)
    u8(if (isTyping) 1 else 0)
    u16(0) // an ordinary chat
    u8(0) // typing, not recording
}

/** The other person may disappear without a word, so stop showing it after a few seconds without a new one. */
class PeerTyping(val memberId: String, val isTyping: Boolean) {
    companion object {
        const val TYPE = 43

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            PeerTyping(memberId = string(), isTyping = u8OrDefault(1) != 0)
        }
    }
}

fun groupTyping(udid: ByteArray, groupId: Long, isTyping: Boolean): Frame = frame(103) {
    u64(groupId)
    raw(udid)
    u8(if (isTyping) 1 else 0)
    u8(0) // typing, not recording
}

class GroupPeerTyping(val groupId: Long, val memberId: String, val isTyping: Boolean) {
    companion object {
        const val TYPE = 102

        fun read(body: ByteArray) = with(ByteReader(body)) {
            GroupPeerTyping(groupId = u64(), memberId = string(), isTyping = u8() != 0)
        }
    }
}
