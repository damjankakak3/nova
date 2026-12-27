package hu.xtn.nova.protocol.contact

import hu.xtn.nova.protocol.wire.buildBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneAddressBookTest {
    @Test
    fun `reads and confirms a part`() {
        val udid = ByteArray(20) { 1 }
        val part = PhoneAddressBook.read(
            buildBytes {
                raw(udid).u32(0).u16(2)
                string("member").string("vid").string("36201234567").string("Anna").string("anna").string("photo")
                u16(1).u32(4).string("detail").u32(0)
                string("").string("").string("36207654321").string("Béla").string("").string("").u16(0).u32(0)
                u16(12).u8(1).u8(1).u32(99)
            },
        )
        assertEquals(listOf("Anna", "Béla"), part.saved.map { it.name })
        assertEquals("photo", part.saved[0].photoId)
        assertNull(part.saved[1].photoId)
        assertTrue(part.isLast)

        val ack = phoneAddressBookAck(udid, part)
        assertEquals(171, ack.type)
        assertContentEquals(buildBytes { raw(udid).u16(12).u8(1).u32(99) }, ack.body)
    }
}
