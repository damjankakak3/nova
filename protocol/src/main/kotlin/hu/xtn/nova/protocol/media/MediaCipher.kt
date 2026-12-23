package hu.xtn.nova.protocol.media

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.crypto.sha256
import org.bouncycastle.crypto.engines.Salsa20Engine
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Encrypts files of any size without holding them in memory. The encrypted file is as long as the original. */
object MediaCipher {
    private val NONCE = "reffub\u0000\u0000".toByteArray(Charsets.US_ASCII)

    /** The [key] to read an encrypted file with, and the [md5] of the encrypted bytes. */
    class Encrypted(val key: MediaKey, val md5: String)

    fun encrypt(input: InputStream, output: OutputStream): Encrypted {
        val key = randomBytes(16)
        val md5 = MessageDigest.getInstance("MD5")
        val digest = transform(key, input, DigestOutputStream(output, md5))
        return Encrypted(MediaKey(key, digest), Base64.getEncoder().encodeToString(md5.digest()))
    }

    /** Do not use what was written to [output] when this throws [DecryptionFailed]. */
    fun decrypt(input: InputStream, output: OutputStream, key: MediaKey) {
        val digest = transform(key.key, input, output, isEncrypted = true)
        if (!MessageDigest.isEqual(digest, key.digest)) throw DecryptionFailed("the file is damaged or was replaced")
    }

    /** Returns the digest of the encrypted side. */
    private fun transform(
        key: ByteArray,
        input: InputStream,
        output: OutputStream,
        isEncrypted: Boolean = false,
    ): ByteArray {
        val seed = sha256(key)
        val cipher = Salsa20Engine().apply { init(true, ParametersWithIV(KeyParameter(hmacSha256(seed, "key")), NONCE)) }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(hmacSha256(seed, "sig"), "HmacSHA256")) }
        val source = ByteArray(64 * 1024)
        val result = ByteArray(source.size)
        while (true) {
            val length = input.read(source)
            if (length < 0) break
            cipher.processBytes(source, 0, length, result, 0)
            output.write(result, 0, length)
            mac.update(if (isEncrypted) source else result, 0, length)
        }
        return mac.doFinal().copyOf(16)
    }
}
