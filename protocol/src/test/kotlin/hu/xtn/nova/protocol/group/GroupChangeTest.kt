package hu.xtn.nova.protocol.group

import hu.xtn.nova.protocol.wire.buildBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupChangeTest {
    private fun change(kind: Long, flags: Long) = GroupChange.read(
        buildBytes {
            raw(ByteArray(20)).u64(7).u64(1).u64(1_766_000_000_000)
            u32(flags).string("bob").u32(kind).string("Bob").string("")
        },
    )

    @Test
    fun `a member who has lost the key is answered by the device the server chose`() {
        val chosen = change(kind = 14, flags = 0x8002)
        assertEquals(GroupChange.Kind.KEY_REQUESTED, chosen.kind)
        assertEquals("bob", chosen.memberId)
        assertTrue(chosen.asksForKey)
        assertFalse(change(kind = 14, flags = 0x0002).asksForKey)
    }

    @Test
    fun `other changes never ask for the key`() {
        assertFalse(change(kind = 1, flags = 0x8000).asksForKey)
        assertFalse(change(kind = 13, flags = 0x8000).asksForKey)
    }
}
