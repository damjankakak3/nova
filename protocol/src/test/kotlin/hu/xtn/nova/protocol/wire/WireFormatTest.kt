package hu.xtn.nova.protocol.wire

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WireFormatTest {
    @Test
    fun `numbers are little endian and strings are NUL-terminated`() {
        val bytes = buildBytes { u16(0x0102).u32(0xfffffffe).string("hé") }
        assertContentEquals(byteArrayOf(2, 1, -2, -1, -1, -1, 4, 0, 'h'.code.toByte(), 0xc3.toByte(), 0xa9.toByte(), 0), bytes)
        with(ByteReader(bytes)) {
            assertEquals(0x0102, u16())
            assertEquals(0xfffffffe, u32())
            assertEquals("hé", string())
            assertEquals(false, hasMore)
        }
    }

    @Test
    fun `fields an older server leaves out read as defaults`() {
        with(ByteReader(buildBytes { u8(7) })) {
            assertEquals(7, u8OrDefault())
            assertEquals(0, u32OrDefault())
            assertEquals("", stringOrDefault())
        }
    }

    @Test
    fun `times come in seconds and in milliseconds`() {
        with(ByteReader(buildBytes { u64(1_798_064_802).u64(1_798_064_802_085).u64(0) })) {
            assertEquals(1_798_064_802_000, time())
            assertEquals(1_798_064_802_085, time())
            assertEquals(0, time())
        }
    }

    @Test
    fun `a corrupt count is rejected before anything is read`() {
        val reader = ByteReader(buildBytes { u32(0xffffffff).u32(1) })
        assertFailsWith<MalformedMessage> { reader.list32(4) { u32() } }
    }
}
