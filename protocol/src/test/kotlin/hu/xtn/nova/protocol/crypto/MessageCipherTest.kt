package hu.xtn.nova.protocol.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

/** The expected values come from Viber's own library, run with these made-up keys. */
class MessageCipherTest {
    private val key = "000102030405060708090a0b0c0d0e0f".hexToBytes()

    @Test
    fun `matches the official implementation`() {
        val sealed = MessageCipher.seal(key, "Viber RE synthetic message".toByteArray(), nonce = 0x0102030405060708)
        assertContentEquals("76b0773a7e0ce3f4a26966ca0d77304cb3e5da4e3beed70de21f".hexToBytes(), sealed.ciphertext)
        assertContentEquals("7e11b8220332265cf1462d442913c10c".hexToBytes(), sealed.tag)
    }

    @Test
    fun `refuses a changed message and a wrong key`() {
        val sealed = MessageCipher.seal(key, "hello".toByteArray())
        val changed = sealed.ciphertext.copyOf().also { it[0]++ }
        assertFailsWith<DecryptionFailed> { MessageCipher.open(key, Sealed(changed, sealed.tag)) }
        assertFailsWith<DecryptionFailed> { MessageCipher.open(ByteArray(16), sealed) }
    }
}

@OptIn(ExperimentalStdlibApi::class)
internal fun String.hexToBytes(): ByteArray = hexToByteArray()
