package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.MessageCipher
import hu.xtn.nova.protocol.crypto.Sealed
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.buildBytes
import hu.xtn.nova.protocol.wire.frame
import hu.xtn.nova.protocol.wire.requireSendable

/**
 * A [GroupSecret] encrypted for the devices of several members: the secret once, and its key wrapped for
 * every session. The advanced [sessions] must be stored before the message that carries this is sent.
 */
class SealedGroupSecret private constructor(
    val key: GroupKey,
    private val sealed: Sealed,
    private val own: List<SessionKeyHeader>,
    private val members: Map<String, List<SessionKeyHeader>>,
    val sessions: Map<String, List<PeerSession>>,
) {
    /**
     * Creates an encrypted group. The server answers with a group id under [context]; the name is part of
     * the secret, so the server never learns it.
     */
    fun createGroup(context: Long, timerSeconds: Int): Frame = frame(307) {
        u32(context)
        u32(key.count)
        bytes32(sealed.ciphertext).raw(sealed.tag)
        raw(key.groupKeyPair.public)
        keyHeaders(own)
        list32(members.entries) { (memberId, headers) -> string(memberId).keyHeaders(headers) }
        u8(0) // regular chat
        u32(timerSeconds.toLong())
        groupAttributes()
        u16(0) // excluded members
    }.requireSendable()

    /** Adds members to the group and gives them its key. */
    fun addMembers(groupId: Long, sequence: Long): Frame = giveKey(groupId, sequence, MEMBER_ROLE, flags = 0)

    /** Gives the group's key again to members who have lost it. Their roles stay as they are. */
    fun restoreKey(groupId: Long, sequence: Long): Frame = giveKey(groupId, sequence, role = 0, flags = RESTORED)

    private fun giveKey(groupId: Long, sequence: Long, role: Long, flags: Long): Frame = frame(322) {
        u64(groupId)
        u32(sequence)
        u32(key.count)
        bytes32(sealed.ciphertext).raw(sealed.tag)
        list(members.entries) { (memberId, headers) ->
            string(memberId)
            string(memberId)
            u32(role)
            keyHeaders(headers)
        }
        u32(flags)
    }.requireSendable()

    /** Turns an unencrypted group into an encrypted one, or replaces a key that was lost. */
    fun secureGroup(groupId: Long): Frame = frame(328) {
        u64(groupId)
        u32(key.count)
        bytes32(sealed.ciphertext).raw(sealed.tag)
        raw(key.groupKeyPair.public)
        keyHeaders(own)
        list32(members.entries) { (memberId, headers) -> string(memberId).keyHeaders(headers) }
    }.requireSendable()

    companion object {
        private const val MEMBER_ROLE = 1L
        private const val RESTORED = 1L

        /** [ownId] may be among [sessions]; its devices then get the secret too. */
        fun seal(secret: GroupSecret, sessions: Map<String, List<PeerSession>>, ownId: String): SealedGroupSecret {
            val messageKey = randomBytes(MessageCipher.KEY_SIZE)
            val wrapped = sessions.mapValues { (memberId, devices) ->
                require(devices.isNotEmpty()) { "no session with $memberId" }
                devices.map { it.wrap(messageKey) }
            }
            val headers = wrapped.mapValues { (_, devices) -> devices.map { SessionKeyHeader(it.session.id, it.header) } }
            return SealedGroupSecret(
                key = secret.key,
                sealed = MessageCipher.seal(messageKey, secret.encode()),
                own = headers[ownId].orEmpty(),
                members = (headers - ownId).toSortedMap(),
                sessions = wrapped.mapValues { (_, devices) -> devices.map { it.session } },
            )
        }
    }
}

/**
 * The unencrypted attributes of a group, all unset. An encrypted group's name is never among
 * them, because the server must not learn it.
 */
internal fun ByteWriter.groupAttributes() {
    string("").string("").string("") // name, filler, uri
    u64(0).u64(0) // icon, background
    string("") // tagline
    u16(0) // tags
    i32(0).i32(0) // location
    string("") // country
    u32(0).u32(0).u32(0) // type, community flags
}

/** A group's secret as one member receives it from another. */
class IncomingGroupSecret(
    /** The sender's session it was encrypted with. */
    val sessionId: Long,
    private val count: Long,
    private val keyHeader: KeyHeader,
    private val sealed: Sealed,
) {
    class Opened(val session: PeerSession, val secret: GroupSecret)

    fun open(session: PeerSession): Opened {
        val unwrapped = session.unwrap(keyHeader)
        return Opened(unwrapped.session, GroupSecret.decode(MessageCipher.open(unwrapped.messageKey, sealed), count))
    }
}

/** A change of an encrypted group's name, readable with the group's key. */
class IncomingGroupName(private val clientId: Long, private val iv: Long, private val count: Long, private val sealed: Sealed) {
    fun open(key: GroupKey): Pair<GroupKey, String> = key.open(count) {
        ByteReader(MessageCipher.open(it, sealed, nonce(clientId, iv))).string()
    }
}

/** A new name for an encrypted group. [key] must be stored before the message that carries this is sent. */
class SealedGroupName private constructor(
    val key: GroupKey,
    private val iv: Long,
    private val count: Long,
    private val sealed: Sealed,
) {
    internal fun write(writer: ByteWriter) {
        writer.bytes32(sealed.ciphertext).u32(iv).u32(count).raw(sealed.tag)
    }

    companion object {
        fun seal(name: String, clientId: Long, key: GroupKey): SealedGroupName {
            val iv = ByteReader(randomBytes(4)).u32()
            val step = key.advance()
            val sealed = MessageCipher.seal(step.messageKey, buildBytes { string(name) }, nonce(clientId, iv))
            return SealedGroupName(step.next, iv, step.count, sealed)
        }
    }
}

class SecureGroupReply(val groupId: Long, val status: Int, val membersWithoutKeys: List<String>) {
    val isAccepted: Boolean get() = status == 0

    companion object {
        const val TYPE = 329

        fun read(body: ByteArray) = with(ByteReader(body)) { SecureGroupReply(u64(), u8(), list(2) { string() }) }
    }
}

/** Asks the other members to send this device the group's key again. Ask at most once a minute per group. */
fun requestGroupKey(groupId: Long): Frame = frame(392) { u64(groupId) }
