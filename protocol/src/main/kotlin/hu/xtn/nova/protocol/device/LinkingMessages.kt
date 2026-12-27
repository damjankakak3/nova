package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.crypto.salsa20
import hu.xtn.nova.protocol.crypto.sha256
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame
import java.security.MessageDigest
import java.util.Base64

/** What the phone scans to link the device that shows it. The counterpart of [PairingCode]. */
internal fun linkingCode(udid: ByteArray, key: KeyPair): String {
    val encoded = Base64.getUrlEncoder().encodeToString(key.public).replace('=', '.')
    return "viber://auth?u=${udid.joinToString("") { "%02x".format(it) }}&k=$encoded&r=1&v=2"
}

/** The phone has scanned the code of this device, which can now activate itself. Confirm it with [linkApprovedAck]. */
internal class LinkApproved(
    val token: Long,
    private val sealedCode: ByteArray,
    private val plainCode: String,
    /** Without the calling code, and only as far as the activation needs it. */
    val phone: String,
    val callingCode: String,
) {
    /** The code is sent in the clear to devices that show a code of version 2, and encrypted for its [key] to others. */
    fun activationCode(key: KeyPair): String =
        plainCode.trim().ifEmpty { String(unseal(key, sealedCode, CODE_NONCE), Charsets.US_ASCII).trim('\u0000', ' ') }

    companion object {
        const val TYPE = 296
        private const val CODE_NONCE = 0x4533544b5a575468 // "hTWZKT3E"

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val token = u64()
            val sealedCode = bytes()
            val plainCode = stringOrDefault()
            stringOrDefault() // the whole phone number
            val callingCode = stringOrDefault()
            LinkApproved(token, sealedCode, plainCode, phone = stringOrDefault(), callingCode.removePrefix("+"))
        }
    }
}

internal fun linkApprovedAck(approval: LinkApproved): Frame = frame(297) { u64(approval.token) }

/**
 * The private half of the identity key that all devices of the account share, which the phone sends to a new one.
 * Confirm it with [sharedIdentityAck].
 */
class SharedIdentity(val token: Long, private val sealed: ByteArray) {
    /** [key] is the one whose public half was in the code that the phone has scanned. */
    fun open(key: KeyPair): KeyPair {
        val identity = unseal(key, sealed, NONCE)
        if (identity.size != KeyPair.KEY_SIZE) throw DecryptionFailed("an identity key of ${identity.size} bytes")
        return KeyPair(identity)
    }

    companion object {
        const val TYPE = 291
        private const val NONCE = 0x343778324c396841 // "Ah9L2x74"

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            SharedIdentity(u64(), bytes())
        }
    }
}

fun sharedIdentityAck(shared: SharedIdentity): Frame = frame(292) { u64(shared.token).u8(1) }

/** Opens what was encrypted with a one-time key pair for [key]: that pair's public key, the ciphertext, and its tag. */
private fun unseal(key: KeyPair, sealed: ByteArray, nonce: Long): ByteArray {
    if (sealed.size < KeyPair.KEY_SIZE + TAG_SIZE) throw DecryptionFailed("only ${sealed.size} bytes")
    val ciphertext = sealed.copyOfRange(KeyPair.KEY_SIZE, sealed.size - TAG_SIZE)
    val secret = sha256(key.agree(sealed.copyOf(KeyPair.KEY_SIZE)))
    val tag = sealed.copyOfRange(sealed.size - TAG_SIZE, sealed.size)
    if (!MessageDigest.isEqual(hmacSha256(secret, ciphertext), tag)) throw DecryptionFailed("wrong tag")
    return salsa20(secret, nonce, ciphertext)
}

private const val TAG_SIZE = 32
