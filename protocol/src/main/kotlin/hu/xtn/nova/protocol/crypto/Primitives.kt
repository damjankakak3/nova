package hu.xtn.nova.protocol.crypto

import hu.xtn.nova.protocol.wire.buildBytes
import org.bouncycastle.crypto.engines.Salsa20Engine
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

fun sha256(vararg parts: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").apply { parts.forEach(::update) }.digest()

fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(::update)
    }.doFinal()

internal fun hmacSha256(key: ByteArray, label: String): ByteArray = hmacSha256(key, label.toByteArray(Charsets.US_ASCII))

/** Encrypts or decrypts; Salsa20 is its own inverse. */
internal fun salsa20(key: ByteArray, nonce: Long, input: ByteArray): ByteArray {
    val engine = Salsa20Engine(20)
    engine.init(true, ParametersWithIV(KeyParameter(key), buildBytes { u64(nonce) }))
    return ByteArray(input.size).also { engine.processBytes(input, 0, input.size, it, 0) }
}

/** An X25519 key pair. */
class KeyPair(val private: ByteArray) {
    init {
        require(private.size == KEY_SIZE)
    }

    val public: ByteArray by lazy { ByteArray(KEY_SIZE).also { X25519.scalarMultBase(private, 0, it, 0) } }

    fun agree(peerPublic: ByteArray): ByteArray {
        require(peerPublic.size == KEY_SIZE)
        return ByteArray(KEY_SIZE).also {
            require(X25519.calculateAgreement(private, 0, peerPublic, 0, it, 0)) { "invalid peer public key" }
        }
    }

    companion object {
        const val KEY_SIZE = 32

        fun generate() = KeyPair(randomBytes(KEY_SIZE))
    }
}
