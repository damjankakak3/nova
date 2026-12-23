package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** Deletes a message for everyone in a direct chat. Answered by [DeletionReply]. */
fun deleteDirectMessage(udid: ByteArray, memberId: String, token: Long, sequence: Long): Frame =
    delete(udid, memberId, groupId = 0, token, sequence)

/** Deletes a message for everyone in a group. Answered by [DeletionReply]. */
fun deleteGroupMessage(udid: ByteArray, groupId: Long, token: Long, sequence: Long): Frame =
    delete(udid, memberId = "", groupId, token, sequence)

private fun delete(udid: ByteArray, memberId: String, groupId: Long, token: Long, sequence: Long) = frame(360) {
    raw(udid)
    u32(sequence)
    string(memberId)
    u64(groupId)
    u64(token)
    u16(0) // an ordinary chat
    u8(0) // leave a trace
}

class DeletionReply(val sequence: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 361

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val sequence = u32()
            u64() // token
            DeletionReply(sequence, isAccepted = u8() == 0)
        }
    }
}

/** Somebody deleted a message for everyone. Confirm it with [deletionAck]. */
class IncomingDeletion(
    /** The other member of a direct chat, or the one who deleted it in a group. */
    val memberId: String,
    /** 0 in a direct chat. */
    val groupId: Long,
    val token: Long,
) {
    companion object {
        const val TYPE = 362

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            IncomingDeletion(string(), u64(), u64())
        }
    }
}

fun deletionAck(udid: ByteArray, deletion: IncomingDeletion): Frame = frame(363) { raw(udid).u64(deletion.token) }
