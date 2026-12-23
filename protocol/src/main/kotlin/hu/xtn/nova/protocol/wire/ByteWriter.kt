package hu.xtn.nova.protocol.wire

import java.io.ByteArrayOutputStream

/** Writes the little-endian fields of an im2 message. The counterpart of [ByteReader]. */
class ByteWriter {
    private val out = ByteArrayOutputStream()

    fun raw(value: ByteArray) = apply { out.write(value, 0, value.size) }
    fun u8(value: Int) = number(value.toLong(), 1)
    fun u16(value: Int) = number(value.toLong(), 2)
    fun u32(value: Long) = number(value, 4)
    fun i32(value: Int) = number(value.toLong(), 4)
    fun u64(value: Long) = number(value, 8)

    fun string(value: String) = apply {
        val encoded = value.toByteArray(Charsets.UTF_8)
        require(encoded.size < 0xffff) { "string too long for the wire: ${encoded.size} bytes" }
        u16(encoded.size + 1).raw(encoded).u8(0)
    }

    fun bytes(value: ByteArray) = apply {
        require(value.size <= 0xffff) { "blob too long for the wire: ${value.size} bytes" }
        u16(value.size).raw(value)
    }

    fun bytes32(value: ByteArray) = u32(value.size.toLong()).raw(value)

    inline fun <T> list(items: Collection<T>, write: ByteWriter.(T) -> Unit) = apply {
        u16(items.size)
        items.forEach { write(it) }
    }

    inline fun <T> list32(items: Collection<T>, write: ByteWriter.(T) -> Unit) = apply {
        u32(items.size.toLong())
        items.forEach { write(it) }
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun number(value: Long, size: Int) = apply {
        for (i in 0 until size) out.write((value ushr (8 * i)).toInt())
    }
}

inline fun buildBytes(write: ByteWriter.() -> Unit): ByteArray = ByteWriter().apply(write).toByteArray()
