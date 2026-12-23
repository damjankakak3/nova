package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.chat.WireContent
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.randomBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PeerSessionTest {
    private val alice = DeviceKeys.generate()
    private val bob = DeviceKeys.generate()

    private fun connect(): Pair<PeerSession, PeerSession> {
        val offer = PreKeyOffer(7, bob.fallback.key.public, bob.fallback.ratchet.public)
        val started = PeerSession.initiate(alice.identity, bob.identity.public, offer)
        return started.session to PeerSession.accept(bob.identity, bob.fallback, alice.identity.public, started.start)
    }

    @Test
    fun `both ends read each other in any order, also after being stored`() {
        var (a, b) = connect()
        val order = Random(1)
        repeat(100) {
            val key = randomBytes(16)
            if (order.nextBoolean()) {
                val sent = a.wrap(key)
                val received = b.unwrap(sent.header)
                assertContentEquals(key, received.messageKey)
                a = PeerSession.decode(sent.session.encode())
                b = PeerSession.decode(received.session.encode())
            } else {
                val sent = b.wrap(key)
                val received = a.unwrap(sent.header)
                assertContentEquals(key, received.messageKey)
                b = sent.session
                a = received.session
            }
        }
    }

    @Test
    fun `a message sent before the peer saw the new epoch is still readable`() {
        val (alice, bob) = connect()
        val key = randomBytes(16)
        val late = alice.wrap(key)
        val answer = bob.wrap(randomBytes(16))
        assertContentEquals(key, answer.session.unwrap(late.header).messageKey)
    }

    @Test
    fun `a peer cannot start an epoch when it is not its turn`() {
        val (alice, _) = connect()
        val header = KeyHeader(epoch = 3, counter = 0, ratchetKey = randomBytes(32), wrappedKey = randomBytes(16))
        assertFailsWith<DecryptionFailed> { alice.unwrap(header) }
    }

    @Test
    fun `a direct message reaches the recipient's devices`() {
        val (alice, _) = connect()
        val content = WireContent(text = "Szia", info = "{}", thumbnail = randomBytes(100))
        val sent = OutgoingDirectMessage.encrypt("bob", 5, content, 1000, 0, listOf(alice), emptyList())
        assertEquals(302, sent.frame.type)
        assertEquals(1, sent.recipientSessions.size)
    }
}
