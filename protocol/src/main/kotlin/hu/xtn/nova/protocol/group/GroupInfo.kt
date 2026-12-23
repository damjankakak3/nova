package hu.xtn.nova.protocol.group

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

data class GroupMember(val memberId: String, val isAdmin: Boolean, val name: String = "", val photoId: String = "")

internal const val ROLE_MEMBER = 1L
internal const val ROLE_ADMIN = 2L

/** A member as most messages describe one. */
internal fun ByteReader.groupMember(): GroupMember {
    val memberId = string()
    val name = string()
    val photoId = string()
    return GroupMember(memberId, isAdmin = u32() == ROLE_ADMIN, name, photoId)
}

/** Answered by [GroupInfoReply]. */
fun groupInfoQuery(udid: ByteArray, groupId: Long, sequence: Long): Frame = frame(104) {
    raw(udid)
    u64(groupId)
    u32(sequence)
}

class GroupInfoReply(
    val sequence: Long,
    val groupId: Long,
    val status: Status,
    /** Empty for an encrypted group, whose name the server does not know. */
    val name: String,
    val iconId: String,
    val isEncrypted: Boolean,
    val isCommunity: Boolean,
    /** Everyone but this account. */
    val members: List<GroupMember>,
    /** Whether this account is an administrator. */
    val isAdmin: Boolean,
    /** What the group has to be changed on top of, see [renameGroup]. */
    val revision: Long,
    val timerSeconds: Int,
) {
    enum class Status { OK, NOT_A_MEMBER, FAILED }

    companion object {
        const val TYPE = 105
        private const val ENCRYPTED = 2

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val groupId = u64()
            val name = string()
            val plainMembers = list(6) { GroupMember(string(), isAdmin = false, string(), string()) }
            val status = Status.entries.getOrElse(u8()) { Status.FAILED }
            val flags = u8OrDefault()
            val sequence = u32OrDefault()
            val attributes = if (hasMore) GroupAttributes.read(this) else null
            val members = if (hasMore) list(10) { groupMember() } else emptyList()
            val role = u32OrDefault()
            GroupInfoReply(
                sequence, groupId, status,
                name = attributes?.name?.ifEmpty { null } ?: name,
                iconId = attributes?.iconId.orEmpty(),
                isEncrypted = flags and ENCRYPTED != 0,
                isCommunity = attributes?.isCommunity == true,
                members = members.ifEmpty { plainMembers },
                isAdmin = role == ROLE_ADMIN,
                revision = attributes?.revision ?: 0,
                timerSeconds = u32OrDefault().toInt(),
            )
        }
    }
}

/** The properties of a group that the server knows. */
class GroupAttributes(
    val name: String,
    val iconId: String,
    val isCommunity: Boolean,
    val revision: Long,
    private val changed: Int,
) {
    val isNameChanged: Boolean get() = changed and CHANGED_NAME != 0
    val isIconChanged: Boolean get() = changed and CHANGED_ICON != 0

    companion object {
        internal const val CHANGED_NAME = 1
        internal const val CHANGED_ICON = 2
        private const val ORDINARY_GROUP = 0L

        internal fun read(reader: ByteReader) = with(reader) {
            val name = string()
            string() // uri
            val iconId = string()
            string() // background
            string() // tagline
            list(2) { string() } // tags
            skip(8) // location
            string() // country
            GroupAttributes(name, iconId, isCommunity = u32() != ORDINARY_GROUP, revision = u32(), changed = u16())
        }
    }
}

/** Asks for all groups of the account. Answered by one or more [RecoveredGroups]. */
fun recoverGroups(udid: ByteArray): Frame = frame(449) { raw(udid) }

class RecoveredGroups(val isLast: Boolean, val people: List<RecoveredPerson>, val groups: List<RecoveredGroup>) {
    companion object {
        const val TYPE = 450

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            skip(1 + 4 + 1) // status, sequence, number of this part
            val isLast = u8() != 0
            val people = list(17) { person() }
            val plain = list(16) {
                val groupId = u64()
                val name = string()
                val members = members()
                val iconId = string()
                skip(2) // flags, own role
                RecoveredGroup(groupId, name, iconId, isEncrypted = false, members)
            }
            val encrypted = list(12) {
                RecoveredGroup(u64(), name = "", iconId = "", isEncrypted = true, members()).also { skip(2) }
            }
            RecoveredGroups(isLast, people, plain + encrypted)
        }

        private fun ByteReader.members() = list(3) { GroupMember(string(), isAdmin = u8() == ROLE_ADMIN.toInt()) }

        private fun ByteReader.person(): RecoveredPerson {
            string() // the key by which other lists could refer to the person
            val memberId = string()
            string() // Viber id
            val phone = string()
            val name = string()
            val photoId = string()
            val encryptedId = string()
            u8() // role
            list(6) { u32() to string() } // details
            return RecoveredPerson(memberId, encryptedId, phone, name, photoId)
        }
    }
}

class RecoveredPerson(val memberId: String, val encryptedId: String, val phone: String, val name: String, val photoId: String)

class RecoveredGroup(
    val groupId: Long,
    val name: String,
    val iconId: String,
    val isEncrypted: Boolean,
    val members: List<GroupMember>,
)
