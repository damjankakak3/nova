package hu.xtn.nova.backup

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class WrongPassword : IOException("the password does not fit")

private val MAGIC = "NovaBackup1".toByteArray()
private const val SALT_SIZE = 16
private const val CHUNK_SIZE = 64 * 1024
private const val TAG_SIZE = 16

/** Whether [start], the first bytes of a file, belongs to something that [SealedOutput] has written. */
fun isSealed(start: ByteArray): Boolean = start.size >= MAGIC.size && start.copyOf(MAGIC.size).contentEquals(MAGIC)

/**
 * Encrypts with a password, chunk by chunk, so that a file of any size needs little memory. The number of each
 * chunk and whether it is the last one are part of the encryption: nothing can be moved, changed or cut off.
 */
class SealedOutput(private val output: OutputStream, password: String) : OutputStream() {
    private val chunks: ChunkCipher
    private val buffer = ByteArray(CHUNK_SIZE)
    private var filled = 0
    private var isClosed = false

    init {
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        chunks = ChunkCipher(Cipher.ENCRYPT_MODE, password, salt)
        output.write(MAGIC)
        output.write(salt)
    }

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

    override fun write(source: ByteArray, offset: Int, length: Int) {
        var position = offset
        while (position < offset + length) {
            if (filled == CHUNK_SIZE) writeChunk(isLast = false)
            val count = minOf(offset + length - position, CHUNK_SIZE - filled)
            source.copyInto(buffer, filled, position, position + count)
            filled += count
            position += count
        }
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        output.use { writeChunk(isLast = true) }
    }

    private fun writeChunk(isLast: Boolean) {
        output.write(chunks.next(buffer, filled, isLast))
        filled = 0
    }
}

/** Reads what [SealedOutput] has written. */
class SealedInput(input: InputStream, password: String) : InputStream() {
    private val input = PushbackInputStream(input.buffered())
    private val chunks: ChunkCipher
    private var chunk: ByteArray
    private var position = 0
    private var isLast = false

    init {
        if (!isSealed(read(MAGIC.size))) throw IOException("not a backup")
        chunks = ChunkCipher(Cipher.DECRYPT_MODE, password, read(SALT_SIZE))
        chunk = try {
            readChunk()
        } catch (failure: GeneralSecurityException) {
            throw WrongPassword().initCause(failure)
        }
    }

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (position == chunk.size) {
            if (isLast) return -1
            chunk = try {
                readChunk()
            } catch (failure: GeneralSecurityException) {
                throw IOException("the backup is damaged", failure)
            }
            position = 0
        }
        val count = minOf(length, chunk.size - position)
        chunk.copyInto(target, offset, position, position + count)
        position += count
        return count
    }

    override fun close() = input.close()

    private fun readChunk(): ByteArray {
        val sealed = read(CHUNK_SIZE + TAG_SIZE)
        val following = input.read()
        if (following < 0) isLast = true else input.unread(following)
        return chunks.next(sealed, sealed.size, isLast)
    }

    /** Fewer than [count] bytes only at the end. */
    private fun read(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var size = 0
        while (size < count) {
            val read = input.read(bytes, size, count - size)
            if (read < 0) break
            size += read
        }
        return bytes.copyOf(size)
    }
}

private class ChunkCipher(private val mode: Int, password: String, salt: ByteArray) {
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val key = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256).let {
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(it).encoded, "AES")
    }
    private var number = 0L

    /** The key is made for one file only, so counting is enough to never use a nonce twice. */
    fun next(chunk: ByteArray, size: Int, isLast: Boolean): ByteArray {
        val nonce = ByteBuffer.allocate(12).putInt(if (isLast) 1 else 0).putLong(number++).array()
        cipher.init(mode, key, GCMParameterSpec(TAG_SIZE * 8, nonce))
        return cipher.doFinal(chunk, 0, size)
    }

    private companion object {
        const val ITERATIONS = 300_000
    }
}
