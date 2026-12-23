package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** [lastOnlineMs] is null if the person hides it. */
class Presence(val memberId: String, val isOnline: Boolean, val lastOnlineMs: Long?)

/** Asks who is online. Ask again to learn about changes. Answered by [PresenceReply]. */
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
                    lastOnlineMs = u64().takeIf { it > 0 }?.times(1000),
                )
            }
            PresenceReply(sequence = u32(), isAccepted = u8OrDefault() == 0, people)
        }
    }
}
