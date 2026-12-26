package hu.xtn.nova.protocol.group

import hu.xtn.nova.protocol.crypto.Sealed
import hu.xtn.nova.protocol.e2e.IncomingGroupName
import hu.xtn.nova.protocol.e2e.IncomingGroupSecret
import hu.xtn.nova.protocol.e2e.KeyHeader
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.acceptedAt
import hu.xtn.nova.protocol.wire.frame

/** Something happened to a group. The key of an encrypted group arrives this way too. Confirm it with [groupChangeAck]. */
class GroupChange(
    val groupId: Long,
    val token: Long,
    val timeMs: Long,
    val kind: Kind,
    /** Who did it; empty if the server does not tell. */
    val memberId: String,
    val memberName: String,
    /** The new name of a group without encryption. */
    val name: String,
    val attributes: GroupAttributes?,
    /** The members it happened to, with their new role. */
    val members: List<GroupMember>,
    /** The new key, for this device. */
    val secret: IncomingGroupSecret?,
    /** The new name of an encrypted group. */
    val encryptedName: IncomingGroupName?,
    /** [memberId] has lost the group's key, and the server has chosen this device to send it again. */
    val asksForKey: Boolean,
) {
    enum class Kind {
        RENAMED, ATTRIBUTES_CHANGED, MEMBERS_ADDED, MEMBER_LEFT, MEMBERS_REMOVED, ROLE_CHANGED, KEY_CHANGED, KEY_RESTORED, KEY_REQUESTED, OTHER
    }

    companion object {
        const val TYPE = 114
        private const val FOR_THIS_DEVICE = 0x8000L

        private fun kindOf(type: Long) = when (type) {
            0L -> Kind.RENAMED
            1L, 4L -> Kind.MEMBERS_ADDED
            2L -> Kind.MEMBER_LEFT
            3L -> Kind.ATTRIBUTES_CHANGED
            10L -> Kind.ROLE_CHANGED
            11L -> Kind.MEMBERS_REMOVED
            12L -> Kind.KEY_CHANGED
            13L -> Kind.KEY_RESTORED
            14L -> Kind.KEY_REQUESTED
            else -> Kind.OTHER
        }

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val groupId = u64()
            val token = u64()
            val timeMs = acceptedAt(token, time())
            val flags = u32()
            val memberId = string()
            val kind = kindOf(u32())
            val memberName = string()
            val name = string()
            stringOrDefault() // old name
            val attributes = if (hasMore) GroupAttributes.read(this) else null
            val members = if (hasMore) list(10) { groupMember() } else emptyList()
            u32OrDefault() // number of the change
            u8OrDefault() // type of the group
            u32OrDefault() // flags
            val keys = if (hasMore) Keys.read(this) else null
            GroupChange(
                groupId, token, timeMs, kind, memberId, memberName, name, attributes, members,
                keys?.secret, keys?.name, asksForKey = kind == Kind.KEY_REQUESTED && flags and FOR_THIS_DEVICE != 0L,
            )
        }

        /** Everything encrypted refers to the sender's device, which is named only between the two parts. */
        private class Keys(val secret: IncomingGroupSecret?, val name: IncomingGroupName?) {
            companion object {
                fun read(reader: ByteReader) = with(reader) {
                    val secretCount = u32()
                    val keyHeader = KeyHeader.read(this)
                    val secret = Sealed(bytes32(), raw(16))
                    val clientId = u32OrDefault()
                    val name = if (hasMore) bytes32() else ByteArray(0)
                    Keys(
                        if (secret.ciphertext.isEmpty()) null else IncomingGroupSecret(clientId, secretCount, keyHeader, secret),
                        if (name.isEmpty()) null else IncomingGroupName(clientId, iv = u32(), count = u32(), Sealed(name, raw(16))),
                    )
                }
            }
        }
    }
}

/** If the change was not [understood], the server has it sent again, or has a member restore the group's key. */
fun groupChangeAck(change: GroupChange, understood: Boolean): Frame = frame(115) {
    val restored = if (change.kind == GroupChange.Kind.KEY_RESTORED) 8 else 0
    u64(change.groupId)
    u64(change.token)
    u16(restored or if (understood) 1 else 0)
}
