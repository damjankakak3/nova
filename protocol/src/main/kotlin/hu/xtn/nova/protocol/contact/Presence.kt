package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

class Presence(val memberId: String, val isOnline: Boolean, val lastOnlineMs: Long?) {
    /** Whether the person has turned the online status off. */
    val isHidden: Boolean get() = !isOnline && lastOnlineMs == null
}

/** Asks who is online. Ask again to learn about changes. Answered by [PresenceReply], which leaves out people who hide it. */
fun presenceQuery(udid: ByteArray, memberIds: List<String>, sequence: Long): Frame = frame(158) {
    raw(udid)
    list(memberIds) { string(it) }
    u32(sequence)
}

class PresenceReply(val sequence: Long, val isAccepted: Boolean, val people: List<Presence>) {
    companion object {
        const val TYPE = 159

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val people = list(11) {
                Presence(
                    memberId = string(),
                    isOnline = u8() != 0,
                    lastOnlineMs = time().takeIf { it > 0 },
                )
            }
            PresenceReply(sequence = u32(), isAccepted = u8OrDefault() == 0, people)
        }
    }
}

/** Shows the online status of this account to others, or hides it. Answered by [OnlineStatusReply]. */
fun shareOnlineStatus(udid: ByteArray, isOn: Boolean): Frame = frame(179) {
    raw(udid)
    u8(if (isOn) 1 else 0)
}

class OnlineStatusReply(val isAccepted: Boolean) {
    companion object {
        const val TYPE = 180

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(21) // udid and the setting
            OnlineStatusReply(u8() == 1)
        }
    }
}
