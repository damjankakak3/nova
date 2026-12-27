package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.wire.buildBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PeerKeyListTest {
    @Test
    fun `finds the token behind the keys`() {
        val body = buildBytes {
            u32(5)
            repeat(5) { string("36201234567").u8(1).raw(ByteArray(32)).u64(5) }
            u64(77).u32(64).raw(ByteArray(64))
        }
        assertEquals(355, body.size) // as seen from the server
        val ack = peerKeyListAck(PeerKeyList.read(body).token)
        assertEquals(347, ack.type)
        assertContentEquals(buildBytes { u64(77) }, ack.body)
    }
}
