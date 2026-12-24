package hu.xtn.nova.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SealedStreamTest {
    private fun seal(content: ByteArray, password: String = "correct horse") = ByteArrayOutputStream().also { output ->
        SealedOutput(output, password).use { sealed -> content.asList().chunked(10_007).forEach { sealed.write(it.toByteArray()) } }
    }.toByteArray()

    private fun open(sealed: ByteArray, password: String = "correct horse") =
        SealedInput(ByteArrayInputStream(sealed), password).use { it.readBytes() }

    @Test
    fun `gives back what was written, also at the borders of chunks`() {
        for (size in listOf(0, 1, 65_535, 65_536, 65_537, 131_072, 200_000)) {
            val content = Random(size).nextBytes(size)
            assertArrayEquals(content, open(seal(content)), "$size bytes")
        }
    }

    @Test
    fun `tells a wrong password from a damaged file`() {
        val sealed = seal(Random(1).nextBytes(200_000))
        assertThrows(WrongPassword::class.java) { open(sealed, "wrong") }
        val damaged = sealed.clone().also { it[150_000] = (it[150_000] + 1).toByte() }
        assertFalse(assertThrows(IOException::class.java) { open(damaged) } is WrongPassword)
    }

    @Test
    fun `notices when the end is missing`() {
        val sealed = seal(Random(2).nextBytes(200_000))
        val header = 11 + 16
        val twoChunks = header + 2 * (65_536 + 16)
        assertThrows(IOException::class.java) { open(sealed.copyOf(twoChunks)) }
        assertThrows(IOException::class.java) { open(sealed.copyOf(sealed.size - 1)) }
    }

    @Test
    fun `recognizes its own files`() {
        assertTrue(isSealed(seal(ByteArray(3))))
        assertFalse(isSealed("{\"udid\":1}".toByteArray()))
        assertFalse(isSealed(ByteArray(0)))
    }
}
