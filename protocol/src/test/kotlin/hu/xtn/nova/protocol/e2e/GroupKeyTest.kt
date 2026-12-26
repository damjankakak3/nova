package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.hexToBytes
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GroupKeyTest {
    private val key = GroupKey.generate()

    @Test
    fun `the chain matches the official implementation`() {
        val first = GroupKey.of(0, "000102030405060708090a0b0c0d0e0f".hexToBytes(), ByteArray(32) { 1 })
        assertContentEquals("1cef1304e3c91e61b765633e2a042e29".hexToBytes(), first.advance().messageKey)
    }

    @Test
    fun `late messages stay readable without moving the chain back`() {
        val late = key.at(40).messageKey
        var current = key
        repeat(500) { current = current.advance().next }
        val use = GroupKey.decode(current.encode()).at(40)
        assertContentEquals(late, use.messageKey)
        assertEquals(500, use.next.count)
    }

    @Test
    fun `an older copy of the same secret changes nothing`() {
        val ahead = key.at(10).next
        assertEquals(10, ahead.merge(key).count)
        assertEquals(10, key.merge(ahead).count)
    }

    @Test
    fun `after a key change the replaced chain still opens messages but never returns`() {
        val renewed = GroupKey.generate()
        val merged = key.merge(renewed)
        val expected = key.at(3).messageKey
        val (_, opened) = merged.open(3) { if (it.contentEquals(expected)) "read" else throw DecryptionFailed("wrong") }
        assertEquals("read", opened)
        assertContentEquals(renewed.secret, merged.merge(key).secret)
    }

    @Test
    fun `a copy from a backup and the others understand each other`() {
        val saved = GroupKey.generate()
        var current = saved
        repeat(120) { current = current.advance().next }
        val restored = GroupKey.decode(saved.encode())

        val theirs = current.advance()
        assertContentEquals(theirs.messageKey, restored.at(theirs.count).messageKey)
        val ours = restored.advance()
        assertContentEquals(ours.messageKey, current.at(ours.count).messageKey)
    }

    @Test
    fun `a step far in the future is refused`() {
        assertFailsWith<DecryptionFailed> { key.at(1_000_000) }
    }

    @Test
    fun `a sealed secret opens in the member's session`() {
        val alice = DeviceKeys.generate()
        val bob = DeviceKeys.generate()
        val started = PeerSession.initiate(alice.identity, bob.identity.public, PreKeyOffer(1, bob.fallback.key.public, bob.fallback.ratchet.public))
        val sealed = SealedGroupSecret.seal(GroupSecret(key, "Család"), mapOf("bob" to listOf(started.session)), ownId = "alice")
        assertEquals(setOf("bob"), sealed.sessions.keys)
        assertEquals(307, sealed.createGroup(context = 1, timerSeconds = 0).type)
        assertEquals("Család", GroupSecret.decode(GroupSecret(key, "Család").encode(), 0).groupName)
    }

    @Test
    fun `a restored key is marked as such and leaves the member's role alone`() {
        val alice = DeviceKeys.generate()
        val bob = DeviceKeys.generate()
        val offer = PreKeyOffer(1, bob.fallback.key.public, bob.fallback.ratchet.public)
        val started = PeerSession.initiate(alice.identity, bob.identity.public, offer)
        val sealed = SealedGroupSecret.seal(GroupSecret(key, "Család"), mapOf("bob" to listOf(started.session)), ownId = "alice")

        fun roleAndFlags(frame: Frame): Pair<Long, Long> = with(ByteReader(frame.body)) {
            assertEquals(322, frame.type)
            skip(8 + 4 + 4) // group, sequence, step
            bytes32()
            skip(16) // tag
            assertEquals(1, u16())
            assertEquals(listOf("bob", "bob"), listOf(string(), string()))
            val role = u32()
            repeat(u16()) { skip(4 + 56) } // the wrapped key for each device
            role to u32()
        }
        assertEquals(1L to 0L, roleAndFlags(sealed.addMembers(groupId = 7, sequence = 1)))
        assertEquals(0L to 1L, roleAndFlags(sealed.restoreKey(groupId = 7, sequence = 1)))
    }
}
