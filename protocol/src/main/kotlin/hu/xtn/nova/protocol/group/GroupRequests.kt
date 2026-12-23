package hu.xtn.nova.protocol.group

import hu.xtn.nova.protocol.e2e.SealedGroupName
import hu.xtn.nova.protocol.e2e.groupAttributes
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** The answer to a change of a group that this device asked for. */
class GroupReply(val sequence: Long, val status: Status) {
    enum class Status { OK, NOT_ALLOWED, NOT_A_MEMBER, TOO_MANY_MEMBERS, OUTDATED, FAILED }

    val isAccepted: Boolean get() = status == Status.OK

    companion object {
        private const val MEMBERS_ADDED = 205
        private const val ATTRIBUTES_CHANGED = 221
        private const val MEMBERS_REMOVED = 271
        private const val ROLE_ASSIGNED = 294
        private const val LEFT = 109

        /** Returns null for any other message. */
        fun read(reply: Frame): GroupReply? = with(ByteReader(reply.body)) {
            if (reply.type !in setOf(MEMBERS_ADDED, ATTRIBUTES_CHANGED, MEMBERS_REMOVED, ROLE_ASSIGNED, LEFT)) return null
            skip(20 + 8) // udid, group
            when (reply.type) {
                MEMBERS_ADDED -> GroupReply(
                    u32(), statusOf(u8(), Status.OK, null, Status.NOT_ALLOWED, Status.TOO_MANY_MEMBERS, Status.NOT_A_MEMBER),
                )
                MEMBERS_REMOVED, ROLE_ASSIGNED ->
                    GroupReply(u32(), statusOf(u8(), Status.OK, null, Status.NOT_ALLOWED, Status.NOT_A_MEMBER))
                LEFT -> {
                    val status = statusOf(u8(), null, Status.OK, Status.OK) // 2: was not a member any more
                    u64OrDefault() // token
                    GroupReply(u32OrDefault(), status)
                }
                else -> {
                    val status = statusOf(u8(), null, Status.OK, Status.NOT_ALLOWED, null, null, null, Status.OUTDATED)
                    u64() // token
                    GroupReply(u32(), status)
                }
            }
        }

        /** The numbers start at 0; null stands for the ones that only mean failure. */
        private fun statusOf(code: Int, vararg meanings: Status?) = meanings.getOrNull(code) ?: Status.FAILED
    }
}

/** The answer to `SealedGroupSecret.createGroup`. */
class GroupCreated(val context: Long, val isAccepted: Boolean, val hasOutdatedKeys: Boolean, val groupId: Long) {
    companion object {
        const val TYPE = 98
        private const val OK = 0L
        private const val OK_ENCRYPTED = 6L
        private const val OUTDATED_DEVICES = 7L

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val status = u32()
            GroupCreated(u32(), status == OK || status == OK_ENCRYPTED, status == OUTDATED_DEVICES, groupId = u64())
        }
    }
}

/** Renames an encrypted group. The [revision] comes from [GroupInfoReply]; an old one is refused as outdated. */
fun renameGroup(udid: ByteArray, groupId: Long, revision: Long, name: SealedGroupName, sequence: Long): Frame =
    changeAttributes(udid, groupId, revision, GroupAttributes.CHANGED_NAME, sequence) {
        groupAttributes()
        name.write(this)
        u8(0) // not a public account
    }

/** Sets the picture of a group to an uploaded file. */
fun changeGroupIcon(udid: ByteArray, groupId: Long, revision: Long, objectId: Long, sequence: Long): Frame =
    changeAttributes(udid, groupId, revision, GroupAttributes.CHANGED_ICON, sequence) { groupAttributes(objectId) }

private fun changeAttributes(
    udid: ByteArray,
    groupId: Long,
    revision: Long,
    changed: Int,
    sequence: Long,
    writeAttributes: ByteWriter.() -> Unit,
): Frame = frame(220) {
    raw(udid)
    u64(groupId)
    u32(sequence)
    u32(revision)
    u16(changed)
    writeAttributes()
}

fun removeGroupMember(udid: ByteArray, groupId: Long, memberId: String, sequence: Long): Frame = frame(295) {
    raw(udid)
    u64(groupId)
    u32(sequence)
    list(listOf(memberId)) { string(it) }
}

fun setGroupAdmin(udid: ByteArray, groupId: Long, memberId: String, isAdmin: Boolean, sequence: Long): Frame = frame(293) {
    raw(udid)
    u64(groupId)
    u32(sequence)
    list(listOf(memberId)) { string(it) }
    u32(if (isAdmin) ROLE_ADMIN else ROLE_MEMBER)
}

fun leaveGroup(udid: ByteArray, groupId: Long, sequence: Long): Frame = frame(108) {
    raw(udid)
    u64(groupId)
    u32(sequence)
    u8(0) // let the others know
}
