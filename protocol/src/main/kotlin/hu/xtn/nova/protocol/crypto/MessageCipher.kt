package hu.xtn.nova.protocol.crypto

import java.security.MessageDigest

class Sealed(val ciphertext: ByteArray, val tag: ByteArray) {
    companion object {
        /** Sent in place of an optional part that is absent. */
        val NONE = Sealed(ByteArray(0), ByteArray(MessageCipher.TAG_SIZE))
    }
}

/** Encrypts a message body under a one-time 16-byte message key (Salsa20, then a truncated HMAC). */
object MessageCipher {
    const val KEY_SIZE = 16
    const val TAG_SIZE = 16

    /** The fixed nonce of everything encrypted for one peer; the message key is never reused. */
    const val DATA_NONCE = 0x64617461L // "data"

    fun seal(key: ByteArray, plaintext: ByteArray, nonce: Long = DATA_NONCE): Sealed {
        val seed = seed(key)
        val ciphertext = salsa20(hmacSha256(seed, "key"), nonce, plaintext)
        return Sealed(ciphertext, tag(seed, ciphertext))
    }

    fun open(key: ByteArray, sealed: Sealed, nonce: Long = DATA_NONCE): ByteArray {
        val seed = seed(key)
        if (!MessageDigest.isEqual(sealed.tag, tag(seed, sealed.ciphertext))) throw DecryptionFailed("wrong message key")
        return salsa20(hmacSha256(seed, "key"), nonce, sealed.ciphertext)
    }

    private fun seed(key: ByteArray): ByteArray {
        require(key.size == KEY_SIZE)
        return sha256(key)
    }

    private fun tag(seed: ByteArray, ciphertext: ByteArray) = hmacSha256(hmacSha256(seed, "sig"), ciphertext).copyOf(TAG_SIZE)
}

/** The message cannot be read with the keys this device has. */
class DecryptionFailed(message: String) : Exception(message)
