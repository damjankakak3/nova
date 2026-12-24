package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.buildBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ReceiptsTest {
    private val udid = ByteArray(20) { it.toByte() }

    @Test
    fun `reading a direct chat is reported like the official app does`() {
        val expected = buildBytes {
            raw(udid)
            string("member")
            u64(77).u32(1).u16(0)
            u8(0).u32(2)
            u32(5).u32(1).u32(1)
        }
        val frame = chatRead(udid, "member", lastToken = 77, hasTimer = false, sequence = 5)
        assertEquals(163, frame.type)
        assertContentEquals(expected, frame.body)
    }

    @Test
    fun `reading a group names each sender once`() {
        val expected = buildBytes {
            raw(udid)
            u64(9).u32(1).u64(77).u32(0)
            u16(2).string("a").string("b")
            u8(1).u32(1)
            u32(5)
        }
        val frame = groupRead(udid, groupId = 9, lastToken = 77, senders = listOf("b", "a", "b"), hasTimer = true, sequence = 5)
        assertEquals(129, frame.type)
        assertContentEquals(expected, frame.body)
    }

    @Test
    fun `the flags tell who has read a chat`() {
        fun event(flags: Long) = ChatReadEvent.read(buildBytes { raw(udid).string("member").u64(77).u32(flags) })
        assertEquals(listOf(true, false, false, true), listOf<Long>(1, 2, 4, 16).map { event(it).isReadBySelf })
        assertEquals(listOf(false, false, true, true), listOf<Long>(1, 2, 4, 16).map { event(it).isReadByOthers })
    }
}
