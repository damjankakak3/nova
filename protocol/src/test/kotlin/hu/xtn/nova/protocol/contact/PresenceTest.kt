package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.buildBytes
import kotlin.test.Test
import kotlin.test.assertEquals

class PresenceTest {
    @Test
    fun `the last time online is in milliseconds, or null if hidden`() {
        val body = buildBytes {
            raw(ByteArray(20))
            list(listOf<Long>(1_798_064_802, 1_798_064_802_085, 0)) { string("id").u8(0).u64(it) }
            u32(7)
            u8(0)
        }
        val reply = PresenceReply.read(body)
        assertEquals(7, reply.sequence)
        assertEquals(listOf(1_798_064_802_000, 1_798_064_802_085, null), reply.people.map { it.lastOnlineMs })
        assertEquals(listOf(false, false, true), reply.people.map { it.isHidden })
    }
}
