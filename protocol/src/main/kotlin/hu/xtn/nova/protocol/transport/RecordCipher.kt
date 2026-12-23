package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.MalformedMessage
import hu.xtn.nova.protocol.wire.buildBytes
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * The encrypted records of a connection: `u16 length | u32 sequence | stream(HMAC | payload)`.
 *
 * The key stream is AES-256 over `sequence | block`, and the sequence only ever grows, so a replayed or
 * reordered record is refused.
 */
internal class RecordCipher(private val keys: ChannelKeys) {
    private var sent = 0L
    private var received = 0L

    fun seal(payload: ByteArray): ByteArray {
        val sequence = ++sent
        val header = buildBytes { u16(payload.size + OVERHEAD).u32(sequence) }
        return header + applyKeyStream(keys.sendCipher, sequence, hmacSha256(keys.sendMac, header, payload) + payload)
    }

    fun open(record: ByteArray): ByteArray {
        if (record.size < OVERHEAD) throw MalformedMessage("record of ${record.size} bytes")
        val sequence = ByteReader(record, 2).u32()
        if (sequence <= received) throw MalformedMessage("record $sequence arrived after $received")
        val plain = applyKeyStream(keys.receiveCipher, sequence, record.copyOfRange(HEADER_SIZE, record.size))
        val payload = plain.copyOfRange(MAC_SIZE, plain.size)
        val mac = hmacSha256(keys.receiveMac, record.copyOf(HEADER_SIZE), payload)
        if (!MessageDigest.isEqual(mac, plain.copyOf(MAC_SIZE))) throw MalformedMessage("record failed authentication")
        received = sequence
        return payload
    }

    private fun applyKeyStream(key: ByteArray, sequence: Long, input: ByteArray): ByteArray {
        val blocks = buildBytes {
            for (block in 1..(input.size + 15) / 16) u32(sequence).u32(block.toLong()).u64(0)
        }
        val aes = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        val stream = aes.doFinal(blocks)
        return ByteArray(input.size) { (input[it].toInt() xor stream[it].toInt()).toByte() }
    }

    companion object {
        private const val HEADER_SIZE = 6
        private const val MAC_SIZE = 32
        private const val OVERHEAD = HEADER_SIZE + MAC_SIZE
    }
}
