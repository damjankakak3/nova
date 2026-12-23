package hu.xtn.nova.protocol.wire

/** Thrown when a server message does not have the expected shape. */
class MalformedMessage(message: String) : IllegalArgumentException(message)

/**
 * Reads the little-endian fields of an im2 message.
 *
 * Servers append fields over time and older ones leave them out, so optional trailing fields are read
 * with the `...OrDefault` variants, which return the default once the message has ended.
 */
class ByteReader(private val data: ByteArray, private var position: Int = 0) {
    val remaining: Int get() = data.size - position
    val hasMore: Boolean get() = remaining > 0

    fun raw(length: Int): ByteArray {
        if (length < 0 || length > remaining) throw MalformedMessage("$length bytes needed, $remaining left")
        return data.copyOfRange(position, position + length).also { position += length }
    }

    fun rest(): ByteArray = raw(remaining)

    fun skip(length: Int) {
        raw(length)
    }

    fun u8(): Int = number(1).toInt()
    fun u16(): Int = number(2).toInt()
    fun u32(): Long = number(4)
    fun i32(): Int = number(4).toInt()

    /** All 64 bits; server tokens use the full range, so compare them with [ULong] semantics. */
    fun u64(): Long = number(8)

    /** A moment in milliseconds. The server sends some in seconds and some in milliseconds, even in the same field. */
    fun time(): Long = u64().let { if (it < LATEST_SECONDS) it * 1000 else it }

    /** A u16-prefixed, NUL-terminated UTF-8 string. A zero prefix means an empty string. */
    fun string(): String {
        val encoded = raw(u16())
        if (encoded.isEmpty()) return ""
        if (encoded.last() != 0.toByte()) throw MalformedMessage("string is not NUL-terminated")
        return String(encoded, 0, encoded.size - 1, Charsets.UTF_8)
    }

    fun bytes(): ByteArray = raw(u16())
    fun bytes32(): ByteArray = raw(checkedCount(u32(), 1))

    /** A u16-counted list; [minItemSize] rejects a corrupt count before anything is allocated. */
    inline fun <T> list(minItemSize: Int = 1, read: ByteReader.() -> T): List<T> =
        List(checkedCount(u16().toLong(), minItemSize)) { read() }

    inline fun <T> list32(minItemSize: Int = 1, read: ByteReader.() -> T): List<T> =
        List(checkedCount(u32(), minItemSize)) { read() }

    fun u8OrDefault(default: Int = 0): Int = if (hasMore) u8() else default
    fun u16OrDefault(default: Int = 0): Int = if (hasMore) u16() else default
    fun u32OrDefault(default: Long = 0): Long = if (hasMore) u32() else default
    fun u64OrDefault(default: Long = 0): Long = if (hasMore) u64() else default
    fun stringOrDefault(default: String = ""): String = if (hasMore) string() else default

    @PublishedApi
    internal fun checkedCount(count: Long, itemSize: Int): Int {
        if (count * itemSize > remaining) throw MalformedMessage("$count items do not fit in $remaining bytes")
        return count.toInt()
    }

    private fun number(size: Int): Long {
        if (size > remaining) throw MalformedMessage("$size bytes needed, $remaining left")
        var value = 0L
        for (i in 0 until size) value = value or ((data[position + i].toLong() and 0xff) shl (8 * i))
        position += size
        return value
    }

    private companion object {
        /** Far in the future in seconds, long ago in milliseconds. */
        const val LATEST_SECONDS = 100_000_000_000L
    }
}
