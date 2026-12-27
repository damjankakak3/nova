package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** A phone number from the account's address book and the member behind it. */
class AddressBookEntry(
    /** Empty if the number does not use Viber. */
    val memberId: String,
    val phone: String,
    /** The name in the address book, not the one the person chose. */
    val name: String,
    val photoId: String?,
)

/** The server's copy of the address book changed. Confirm it with [addressBookUpdateAck] even if it does not apply. */
class AddressBookUpdate(
    val token: Long,
    private val baseRevision: Long,
    val revision: Long,
    val saved: List<AddressBookEntry>,
    /** These numbers no longer use Viber. */
    val removedPhones: List<String>,
) {
    /** An update only makes sense on top of the revision it was made for. Before the first one that is 0. */
    fun appliesTo(currentRevision: Long) = baseRevision == currentRevision && revision > currentRevision

    companion object {
        const val TYPE = 423

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val baseRevision = u32()
            val revision = u32()
            val added = list32(18) { entry() }
            val changed = list32(18) { entry() }
            val removedPhones = list32(2) { string() }
            AddressBookUpdate(u64(), baseRevision, revision, added + changed, removedPhones)
        }
    }
}

private fun ByteReader.entry(): AddressBookEntry {
    val memberId = string()
    string() // Viber id
    val phone = string()
    val name = string()
    string() // name to sort by
    val photoId = string()
    details()
    u32() // flags
    return AddressBookEntry(memberId, phone, name, photoId.ifBlank { null })
}

fun addressBookUpdateAck(udid: ByteArray, token: Long, revision: Long): Frame = frame(281) {
    raw(udid)
    u64(token)
    u16(0)
    u32(revision)
}

/** A part of the address book of the phone that this device is linked to. Repeated until [phoneAddressBookAck]. */
class PhoneAddressBook(val saved: List<AddressBookEntry>, val revision: Int, val isLast: Boolean, val sequence: Long) {
    companion object {
        const val TYPE = 410

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            skip(4) // context
            val saved = list(18) { entry() }
            val revision = u16()
            val isLast = u8() != 0
            skip(1) // whether this replaces everything before
            PhoneAddressBook(saved, revision, isLast, u32())
        }
    }
}

fun phoneAddressBookAck(udid: ByteArray, part: PhoneAddressBook): Frame = frame(171) {
    raw(udid)
    u16(part.revision)
    u8(if (part.isLast) 1 else 0)
    u32(part.sequence)
}
