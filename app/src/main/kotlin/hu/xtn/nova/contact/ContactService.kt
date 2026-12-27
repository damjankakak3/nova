package hu.xtn.nova.contact

import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.engine.Cooldown
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.engine.Origin
import hu.xtn.nova.engine.runCatchingNetwork
import hu.xtn.nova.protocol.chat.EventKind
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.contact.AddressBookEntry
import hu.xtn.nova.protocol.contact.AddressBookUpdate
import hu.xtn.nova.protocol.contact.LookupReply
import hu.xtn.nova.protocol.contact.MAX_PEOPLE_PER_LOOKUP
import hu.xtn.nova.protocol.contact.Person
import hu.xtn.nova.protocol.contact.PhoneAddressBook
import hu.xtn.nova.protocol.contact.addressBookUpdateAck
import hu.xtn.nova.protocol.contact.lookUpMembers
import hu.xtn.nova.protocol.contact.lookUpPhones
import hu.xtn.nova.protocol.contact.phoneAddressBookAck
import hu.xtn.nova.protocol.wire.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/** What the server tells about a person in passing. What is empty is unknown. */
class Profile(
    val memberId: String,
    val name: String = "",
    val photoId: String = "",
    val phone: String = "",
    val encryptedId: String = "",
)

/** Knows who the people behind the server's ids are. */
class ContactService(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val addressBook: AddressBook,
    private val messageStore: MessageStore,
    private val scope: CoroutineScope,
) {
    private val contacts = database.contacts()
    private val counters = database.counters()
    private val lookups = Cooldown(60 * 60_000)

    fun register() {
        client.on(AddressBookUpdate.TYPE) { apply(AddressBookUpdate.read(it)) }
        if (account.isLinked) client.on(PhoneAddressBook.TYPE) { body ->
            val part = PhoneAddressBook.read(body)
            save(part.saved)
            if (part.isLast) counters.put(Counter(PHONE_ADDRESS_BOOK, part.revision.toLong()))
            client.send(phoneAddressBookAck(account.credentials.udid, part))
        }
    }

    /** The member id behind any id the server uses for a person, or the given id while the person is unknown. */
    suspend fun resolve(id: String): String = contacts.findByAnyId(id)?.memberId ?: id

    /** Remembers what a message told about its sender. */
    suspend fun learn(memberId: String, name: String = "") = learn(listOf(Profile(memberId, name)))

    /** Remembers what the server told about people in passing, and looks up the rest of those who are new. */
    suspend fun learn(everyone: List<Profile>) {
        // The server names people it knows nothing about by their phone number. The real id comes with the group's next update.
        val profiles = everyone.filterNot { isPhoneNumber(it.memberId) }
        val known = profiles.map { contacts.find(it.memberId) }
        val updated = profiles.zip(known) { profile, contact ->
            val before = contact ?: Contact(profile.memberId)
            before.copy(
                name = profile.name.takeUnless(::isPhoneNumber).orEmpty().ifEmpty { before.name },
                photoId = profile.photoId.ifEmpty { before.photoId },
                phone = profile.phone.ifEmpty { null }?.let { "+" + it.removePrefix("+") } ?: before.phone,
                encryptedId = profile.encryptedId.ifEmpty { before.encryptedId },
            )
        }
        val changed = updated.filterIndexed { index, contact -> contact != known[index] }
        if (changed.isNotEmpty()) contacts.put(changed)
        updated.filter { it.encryptedId.isEmpty() && lookups.tryUse(it.memberId) }
            .chunked(MAX_PEOPLE_PER_LOOKUP) { people -> lookUpLater(people.map { it.memberId }) }
    }

    /** Fetches this account's own name and photo, and the ids others know it by. */
    fun refreshSelf() = lookUpLater(listOf(account.memberId))

    /** Finds the Viber user behind a phone number in international format. */
    suspend fun lookUp(phone: String): Contact? {
        store(lookUp { sequence -> lookUpPhones(account.credentials.udid, listOf(phone), sequence) })
        return contacts.findByAnyId(phone)
    }

    /** Finds out who in this phone's address book uses Viber. */
    suspend fun syncAddressBook() {
        val names = addressBook.read(account.country)
        val known = contacts.all().associateBy { it.phone }
        // A linked device also gets the names from the address book of the other phone, which this one may not know.
        fun nameOf(contact: Contact) = names[contact.phone] ?: if (account.isLinked) contact.savedName else ""
        contacts.put(
            known.values.filter { it.phone.isNotEmpty() && it.savedName != nameOf(it) }.map { it.copy(savedName = nameOf(it)) },
        )
        for (phones in (names.keys - known.keys).filter { lookups.tryUse(it) }.chunked(MAX_PEOPLE_PER_LOOKUP)) {
            store(lookUp { sequence -> lookUpPhones(account.credentials.udid, phones, sequence) }, names)
        }
    }

    suspend fun setBlocked(memberId: String, isBlocked: Boolean) = contacts.setBlocked(memberId, isBlocked)

    /** Notes in the chat that a person's safety number has changed. */
    suspend fun onIdentityChanged(memberId: String) {
        val chat = database.chats().findDirect(memberId) ?: return
        val now = System.currentTimeMillis()
        messageStore.addEvent(chat, MessageContent.Event(EventKind.SAFETY_NUMBER_CHANGED), Origin(token = null, memberId, now))
    }

    /** Has the server send the whole address book once more, as it does to a new device. */
    suspend fun forgetRevision() {
        counters.remove(ADDRESS_BOOK)
        counters.remove(PHONE_ADDRESS_BOOK)
    }

    private fun lookUpLater(memberIds: List<String>) = scope.launch {
        runCatchingNetwork {
            store(lookUp { sequence -> lookUpMembers(account.credentials.udid, memberIds, sequence) })
        }
    }

    private suspend fun lookUp(query: (sequence: Long) -> Frame): List<Person> {
        val sequence = client.nextSequence()
        val answer = client.request(query(sequence)) {
            it.type == LookupReply.TYPE && LookupReply.read(it.body).sequence == sequence
        }
        val reply = LookupReply.read(answer.body)
        if (!reply.isAccepted) throw IOException("the server refused a lookup")
        return reply.people.filterNotNull()
    }

    private suspend fun store(people: List<Person>, savedNames: Map<String, String> = emptyMap()) = database.withTransaction {
        contacts.put(
            people.map { person ->
                val known = contacts.find(person.memberId) ?: Contact(person.memberId)
                val phone = person.phone.ifEmpty { null }?.let { "+" + it.removePrefix("+") } ?: known.phone
                known.copy(
                    encryptedId = person.encryptedMemberId ?: known.encryptedId,
                    phone = phone,
                    name = person.name.takeUnless(::isPhoneNumber).orEmpty().ifEmpty { known.name },
                    savedName = savedNames[phone] ?: known.savedName,
                    photoId = person.photoId.orEmpty(),
                )
            },
        )
    }

    private suspend fun apply(update: AddressBookUpdate) {
        val revision = counters.get(ADDRESS_BOOK) ?: 0
        // The first address book of a linked device is a [PhoneAddressBook], so the revisions here start anywhere.
        val isApplicable = if (account.isLinked) update.revision > revision else update.appliesTo(revision)
        if (isApplicable) {
            database.withTransaction {
                save(update.saved)
                counters.put(Counter(ADDRESS_BOOK, update.revision))
            }
        }
        client.send(addressBookUpdateAck(account.credentials.udid, update.token, maxOf(revision, update.revision)))
    }

    private suspend fun save(entries: List<AddressBookEntry>) {
        // On a linked device they come from the other phone, but a name that was saved on this one goes first.
        val ownNames = if (account.isLinked) addressBook.read(account.country) else emptyMap()
        database.withTransaction {
            contacts.put(
                entries.filter { it.memberId.isNotEmpty() }.map {
                    val known = contacts.find(it.memberId) ?: Contact(it.memberId)
                    val phone = "+" + it.phone.removePrefix("+")
                    known.copy(phone = phone, savedName = ownNames[phone] ?: it.name, photoId = it.photoId ?: known.photoId)
                },
            )
        }
    }

    companion object {
        private const val ADDRESS_BOOK = "address book"

        /** Counts the address books that the phone of a linked device has shared. */
        const val PHONE_ADDRESS_BOOK = "phone address book"
    }
}

/** Whether a name or an id is only a phone number, which the server sends for people without a name. */
private fun isPhoneNumber(text: String) = PHONE_NUMBER.matches(text.trim())

private val PHONE_NUMBER = Regex("\\+?[0-9]{7,16}")
