package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.sha256
import java.math.BigInteger

/**
 * The number two people compare to be sure that nobody sits between them. Both get the same one, and it
 * changes when either of them gets a new identity key. Twelve groups of four digits.
 */
fun safetyNumber(identity: KeyPair, peerIdentityKey: ByteArray): String {
    val hash = sha256(identity.agree(peerIdentityKey)).copyOf(20)
    hash[19] = (hash[19].toInt() and 0x7f).toByte() // so that 48 digits are always enough
    val number = BigInteger(1, hash.reversedArray()).toString().padStart(48, '0')
    return number.chunked(4).joinToString("-")
}
