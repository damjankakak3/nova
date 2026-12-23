package hu.xtn.nova.protocol.group

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** Creates the group's invite link, or returns the existing one. The link shows [groupName]. Answered by [GroupInvite]. */
fun groupInviteQuery(groupId: Long, groupName: String, sequence: Long): Frame = frame(487) {
    u32(sequence)
    u64(groupId)
    string(groupName)
    bytes32(ByteArray(0)) // the group's key, for clients that let guests read older messages
    raw(ByteArray(16))
    bytes32(ByteArray(0))
}

class GroupInvite(val sequence: Long, val link: String?) {
    companion object {
        const val TYPE = 488

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val sequence = u32()
            u64() // group
            val isAccepted = u32() == 0L
            GroupInvite(sequence, string().takeIf { isAccepted && it.isNotEmpty() })
        }
    }
}

/** Makes the group's invite link useless. Answered by [GroupInviteRevoked]. */
fun revokeGroupInvite(groupId: Long, sequence: Long): Frame = frame(493) {
    u32(sequence)
    u64(groupId)
}

class GroupInviteRevoked(val sequence: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 494

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val sequence = u32()
            u64() // group
            GroupInviteRevoked(sequence, isAccepted = u32() == 0L)
        }
    }
}

/** Joins a group through the last part of its invite link. Answered by [GroupJoined]. */
fun joinGroup(invite: String, sequence: Long): Frame = frame(489) {
    string(invite)
    u32(sequence)
    u64(0) // the server finds the group
    raw(ByteArray(16))
}

class GroupJoined(val sequence: Long, val groupId: Long, val name: String, val status: Status) {
    enum class Status { OK, FAILED, NO_SUCH_INVITE, TOO_MANY_MEMBERS }

    companion object {
        const val TYPE = 490

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val sequence = u32()
            val groupId = u64()
            val status = when (u32()) {
                0L, 4L -> Status.OK // 4: already a member
                3L, 5L -> Status.NO_SUCH_INVITE
                6L -> Status.TOO_MANY_MEMBERS
                else -> Status.FAILED
            }
            bytes32() // key
            u32() // version of the key
            GroupJoined(sequence, groupId, name = string(), status)
        }
    }
}
