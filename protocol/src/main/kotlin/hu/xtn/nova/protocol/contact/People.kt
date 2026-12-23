package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** A Viber user as the server describes them. */
class Person(
    /** The id that chats, groups and key exchange use. */
    val memberId: String,
    /** Some messages name the user by this id instead. */
    val encryptedMemberId: String?,
    /** Sometimes empty or without the leading "+". */
    val phone: String,
    val name: String,
    /** See `MediaServer.downloadPhoto`. */
    val photoId: String?,
)

const val MAX_PEOPLE_PER_LOOKUP = 50

/** Asks who uses these phone numbers, given in the international format with "+". Answered by [LookupReply]. */
fun lookUpPhones(udid: ByteArray, phones: List<String>, sequence: Long): Frame = lookUp(udid, phones, BY_PHONE, sequence)

/** Asks for the details of these members. Answered by [LookupReply]. */
fun lookUpMembers(udid: ByteArray, memberIds: List<String>, sequence: Long): Frame =
    lookUp(udid, memberIds, BY_MEMBER_ID, sequence)

private const val BY_PHONE = 0
private const val BY_MEMBER_ID = 1

private fun lookUp(udid: ByteArray, ids: List<String>, kind: Int, sequence: Long): Frame {
    require(ids.size in 1..MAX_PEOPLE_PER_LOOKUP)
    return frame(412) {
        raw(udid)
        list(ids) { string(it) }
        u8(kind)
        u32(sequence)
    }
}

class LookupReply(
    val sequence: Long,
    val isAccepted: Boolean,
    /** In the order that was asked; null where nobody uses Viber. */
    val people: List<Person?>,
) {
    companion object {
        const val TYPE = 413
        private const val REGISTERED = 1

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val status = u32()
            LookupReply(sequence = u32(), isAccepted = status == 0L, people = list(13) { person() })
        }

        private fun ByteReader.person(): Person? {
            val phone = string()
            val memberId = string()
            string() // Viber id
            val photoId = string()
            val name = string()
            val details = details()
            val status = u8()
            if (status != REGISTERED || memberId.isBlank()) return null
            return Person(
                memberId = memberId,
                encryptedMemberId = details[ENCRYPTED_MEMBER_ID],
                phone = phone,
                name = name.ifBlank { details[SENDER_NAME] ?: details[ALIAS].orEmpty() },
                photoId = photoId.ifBlank { details[PHOTO] ?: details[ALIAS_PHOTO] },
            )
        }
    }
}

/** Asks for the encrypted ids of these members. Answered by [EncryptedMemberIds]. */
fun encryptedMemberIdsQuery(memberIds: List<String>, sequence: Long): Frame {
    require(memberIds.size in 1..MAX_PEOPLE_PER_LOOKUP)
    return frame(536) {
        u32(sequence)
        list(memberIds) { string(it) }
    }
}

class EncryptedMemberIds(val sequence: Long, val isAccepted: Boolean, val byMemberId: Map<String, String>) {
    companion object {
        const val TYPE = 537

        fun read(body: ByteArray) = with(ByteReader(body)) {
            EncryptedMemberIds(
                sequence = u32(),
                isAccepted = u32() == 0L,
                byMemberId = list(4) { string() to string() }.toMap(),
            )
        }
    }
}

private const val ENCRYPTED_MEMBER_ID = 2L
private const val PHOTO = 3L
private const val SENDER_NAME = 4L
private const val ALIAS = 14L
private const val ALIAS_PHOTO = 15L

/** The optional details of a person, without the blank ones. */
internal fun ByteReader.details(): Map<Long, String> = list(6) { u32() to string() }.filter { it.second.isNotBlank() }.toMap()
