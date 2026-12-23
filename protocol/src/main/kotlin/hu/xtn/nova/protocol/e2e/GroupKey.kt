package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.MessageCipher
import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.crypto.sha256
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.ByteWriter
import hu.xtn.nova.protocol.wire.buildBytes

/**
 * The key chain all members of a group share. Every message moves it one step forward, and each step is
 * derived from the one before, so whoever knows a step can compute all later ones.
 *
 * Immutable. [groupKeyPair] identifies the chain: a new secret always comes with a new pair.
 */
class GroupKey private constructor(
    val groupKeyPair: KeyPair,
    /** Newest first. The older ones are kept for messages that arrive late. */
    private val steps: List<Step>,
    /** The chain before the last key change, for messages sent before everyone had the new one. */
    private val replaced: GroupKey?,
) {
    private class Step(val count: Long, val key: ByteArray)
    class Use(val next: GroupKey, val count: Long, val messageKey: ByteArray)

    val count: Long get() = steps.first().count

    /** The current step, as it is handed to new members. */
    val secret: ByteArray get() = steps.first().key

    /** Takes the next step, for sending. */
    fun advance(): Use = at(count + 1)

    /** The message key at [count], moving the chain forward when it is behind. */
    fun at(count: Long): Use {
        val start = steps.firstOrNull { it.count <= count }
            ?: throw DecryptionFailed("group key step $count is older than ${steps.last().count}")
        if (count - start.count > MAX_STEPS) throw DecryptionFailed("group key step $count is too far from ${start.count}")
        var key = start.key
        repeat((count - start.count).toInt()) { key = hmacSha256(sha256(key), "ratc").copyOf(MessageCipher.KEY_SIZE) }
        val next = if (count > this.count) copy(steps = advanceTo(Step(count, key))) else this
        return Use(next, count, key)
    }

    /** Reads with this chain, or with the one it replaced. [open] must throw [DecryptionFailed] on a wrong key. */
    fun <T> open(count: Long, open: (messageKey: ByteArray) -> T): Pair<GroupKey, T> = try {
        val use = at(count)
        use.next to open(use.messageKey)
    } catch (failure: DecryptionFailed) {
        val older = replaced ?: throw failure
        val use = runCatching { older.at(count) }.getOrElse { throw failure }
        val result = runCatching { open(use.messageKey) }.getOrElse { throw failure }
        copy(replaced = use.next) to result
    }

    /**
     * Combines this chain with a secret another member sent. Secrets can be delivered late or twice, so
     * they never move the chain backwards, and one from the replaced chain is ignored.
     */
    fun merge(received: GroupKey): GroupKey = when {
        isSameChain(received) ->
            if (received.count > count) copy(steps = advanceTo(received.steps.first()))
            else copy(steps = (steps + received.steps).distinctBy { it.count }.sortedByDescending { it.count })
        replaced?.isSameChain(received) == true -> this
        else -> GroupKey(received.groupKeyPair, received.steps, replaced = copy(replaced = null))
    }

    private fun isSameChain(other: GroupKey) = groupKeyPair.private.contentEquals(other.groupKeyPair.private)

    /** Keeps the first known step and some of the later ones, so that late messages stay cheap to reach. */
    private fun advanceTo(step: Step): List<Step> {
        val passed = steps.first()
        val isMilestone = steps.size == 1 || passed.count - steps[1].count >= KEEP_EVERY
        val older = if (isMilestone) steps else steps.drop(1)
        val kept = listOf(step) + older
        return if (kept.size <= MAX_KEPT) kept else kept.take(MAX_KEPT - 1) + kept.last()
    }

    private fun copy(steps: List<Step> = this.steps, replaced: GroupKey? = this.replaced) =
        GroupKey(groupKeyPair, steps, replaced)

    fun encode(): ByteArray = buildBytes {
        writeChain(this@GroupKey)
        replaced?.let { writeChain(it) }
    }

    private fun ByteWriter.writeChain(chain: GroupKey) {
        raw(chain.groupKeyPair.private)
        list(chain.steps) { u32(it.count).raw(it.key) }
    }

    companion object {
        private const val KEEP_EVERY = 50
        private const val MAX_KEPT = 8
        private const val MAX_STEPS = 4096

        fun of(count: Long, secret: ByteArray, groupPrivateKey: ByteArray) =
            GroupKey(KeyPair(groupPrivateKey), listOf(Step(count, secret)), replaced = null)

        fun generate(): GroupKey {
            val private = randomBytes(KeyPair.KEY_SIZE)
            private[0] = (private[0].toInt() and 0xf8).toByte()
            private[31] = (private[31].toInt() and 0x7f or 0x40).toByte()
            return of(count = 0, randomBytes(MessageCipher.KEY_SIZE), private)
        }

        fun decode(bytes: ByteArray): GroupKey = with(ByteReader(bytes)) {
            fun chain() = GroupKey(KeyPair(raw(32)), steps = list(20) { Step(u32(), raw(16)) }, replaced = null)
            val current = chain()
            if (hasMore) current.copy(replaced = chain()) else current
        }
    }
}

/** What a member who creates or re-keys a group sends to the others, each of whom gets [messageKey] wrapped. */
class GroupSecret(val key: GroupKey, val groupName: String) {
    fun encode(): ByteArray = buildBytes {
        raw(key.secret).raw(key.groupKeyPair.private).string(groupName)
    }

    companion object {
        fun decode(plaintext: ByteArray, count: Long): GroupSecret = with(ByteReader(plaintext)) {
            GroupSecret(GroupKey.of(count, secret = raw(16), groupPrivateKey = raw(32)), groupName = string())
        }
    }
}
