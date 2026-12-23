package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.crypto.salsa20
import hu.xtn.nova.protocol.crypto.sha256
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.buildBytes
import java.nio.ByteBuffer

private const val KIND_OFFER = 0x33
private const val KIND_SIGNALS = 0x34

/** The key with which both ends of a call encrypt their signals: the hash of the offer the call began with. */
class CallKey(offer: String) {
    private val key = sha256(offer.toByteArray())

    internal fun seal(signals: String, identity: KeyPair): ByteArray {
        val nonce = randomBytes(8)
        val ciphertext = salsa20(key, nonce.toLong(), signals.toByteArray())
        return signed(KIND_SIGNALS, identity, ciphertext + key) + nonce + ciphertext
    }

    /** Null if [sealed] was made with another key. */
    internal fun open(sealed: ByteArray): String? = with(ByteReader(sealed)) {
        if (u8() != KIND_SIGNALS) return null
        skip(3)
        val signer = raw(KeyPair.KEY_SIZE)
        val signature = raw(IdentitySignature.SIZE)
        val nonce = raw(8)
        val ciphertext = rest()
        if (!IdentitySignature.verify(signature, ciphertext + key, signer)) return null
        String(salsa20(key, nonce.toLong(), ciphertext))
    }
}

/** Proves whose offer it is. The signature covers the text followed by its length in decimal digits. */
internal fun signOffer(offer: String, identity: KeyPair): ByteArray {
    val text = offer.toByteArray()
    return signed(KIND_OFFER, identity, text + text.size.toString().toByteArray())
}

private fun signed(kind: Int, identity: KeyPair, content: ByteArray): ByteArray = buildBytes {
    u8(kind).u8(0x10).u8(0).u8(0x9f)
    raw(identity.public)
    raw(IdentitySignature.sign(identity, content))
}

/** The nonce is the only big-endian number of the protocol. */
private fun ByteArray.toLong(): Long = ByteBuffer.wrap(this).long
