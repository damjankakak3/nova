package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

private const val TIMER_CHANGED = 1

/** Has new messages in a chat disappear [seconds] after they were read; 0 turns that off. Name one of the two ids. */
fun setTimer(memberId: String?, groupId: Long?, seconds: Int, sequence: Long): Frame = frame(478) {
    require((memberId == null) != (groupId == null)) { "a timer belongs to one chat" }
    u32(sequence)
    string(memberId.orEmpty())
    u64(groupId ?: 0)
    u8(TIMER_CHANGED)
    u32(seconds.toLong())
}

class SetTimerReply(val sequence: Long, val token: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 479

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val isAccepted = u8() == 1
            SetTimerReply(sequence = u32(), token = u64(), isAccepted)
        }
    }
}

/** Something about a chat with disappearing messages. Confirm it with [timerEventAck]. */
class TimerEvent(
    /** The other person in a direct chat, or the member of the group who did it. */
    val memberId: String,
    /** 0 in a direct chat. */
    val groupId: Long,
    val token: Long,
    val kind: Kind,
    val timerSeconds: Int,
) {
    /** [CHAT_STARTED] only announces the timer of a new chat. */
    enum class Kind { CHAT_STARTED, TIMER_CHANGED, SCREENSHOT_TAKEN, OTHER }

    companion object {
        const val TYPE = 480

        fun read(body: ByteArray) = with(ByteReader(body)) {
            TimerEvent(
                memberId = string(),
                groupId = u64(),
                token = u64(),
                kind = Kind.entries.getOrElse(u8()) { Kind.OTHER },
                timerSeconds = u32().toInt(),
            )
        }
    }
}

fun timerEventAck(event: TimerEvent): Frame = frame(481) {
    u64(event.token)
    u16(0)
}
