package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.randomBytes
import org.bouncycastle.math.ec.ECFieldElement
import org.bouncycastle.math.ec.custom.djb.Curve25519
import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.math.BigInteger
import java.security.MessageDigest

/**
 * Ed25519 signatures made with an X25519 identity key.
 *
 * X25519 public keys lack the sign that Ed25519 public keys have, so it travels in the unused top bit of
 * the signature. XEdDSA solves this differently and is not compatible.
 */
internal object IdentitySignature {
    const val SIZE = 64

    private val order = BigInteger("7237005577332262213973186563042994240857116359379907606001950938285454250989")
    private val curve = Curve25519()

    /** The curve is computed in Weierstrass form, where x is shifted by this against X25519. */
    private val shift = field("2aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaad2451")
    private val base = curve.createPoint(
        BigInteger("2aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaad245a", 16),
        BigInteger("20ae19a1b8a086b4e01edd2c7748d14c923d4d7e6d7c61b229e9c5a27eced3d9", 16),
    )

    /** The square root of -486664, which scales x between the two forms of the curve. */
    private val scale = field("70d9120b9f5ff9442d84f723fc03b0813a5e2c2eb482e57d3391fb5500ba81e7")

    fun sign(identity: KeyPair, message: ByteArray): ByteArray {
        val secret = identity.private.copyOf()
        secret[0] = (secret[0].toInt() and 0xf8).toByte()
        secret[31] = (secret[31].toInt() and 0x3f or 0x40).toByte()
        val secretScalar = scalar(secret)
        val publicKey = basePointTimes(secretScalar)

        val once = scalar(sha512(secret, message, randomBytes(64))).mod(order)
        val commitment = basePointTimes(once)
        val challenge = scalar(sha512(commitment, publicKey, message))
        val proof = littleEndian((once + challenge * secretScalar).mod(order))
        proof[31] = (proof[31].toInt() or (publicKey[31].toInt() and 0x80)).toByte()
        return commitment + proof
    }

    fun verify(signature: ByteArray, message: ByteArray, identityKey: ByteArray): Boolean {
        val publicKey = littleEndian(edwardsY(curve.fromBigInteger(scalar(identityKey))).toBigInteger())
        publicKey[31] = (publicKey[31].toInt() or (signature[63].toInt() and 0x80)).toByte()
        val plain = signature.copyOf()
        plain[63] = (plain[63].toInt() and 0x7f).toByte()
        return Ed25519.verify(plain, 0, publicKey, 0, message, 0, message.size)
    }

    /** In the encoding of Ed25519: y, with the lowest bit of x on top. */
    private fun basePointTimes(scalar: BigInteger): ByteArray {
        val point = base.multiply(scalar).normalize()
        val u = point.affineXCoord.subtract(shift)
        val x = u.multiply(scale).divide(point.affineYCoord)
        return littleEndian(edwardsY(u).toBigInteger()).also {
            if (x.testBitZero()) it[31] = (it[31].toInt() or 0x80).toByte()
        }
    }

    private fun edwardsY(u: ECFieldElement): ECFieldElement = u.subtract(field("1")).divide(u.addOne())

    private fun field(hex: String): ECFieldElement = curve.fromBigInteger(BigInteger(hex, 16))

    private fun scalar(littleEndian: ByteArray) = BigInteger(1, littleEndian.reversedArray())

    private fun littleEndian(number: BigInteger): ByteArray =
        number.toByteArray().reversedArray().copyOf(32)

    private fun sha512(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").apply { parts.forEach(::update) }.digest()
}
