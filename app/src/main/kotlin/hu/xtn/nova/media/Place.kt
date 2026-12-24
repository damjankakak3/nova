package hu.xtn.nova.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Blanks where [photo] was taken. The picture itself is not touched, nor encoded anew. The formats differ in where they
 * keep this, and a file may hold several pictures, so the whole of it is searched for the data that cameras add.
 */
fun removePlaceFromPhoto(photo: File) {
    RandomAccessFile(photo, "rw").use { file ->
        val data = file.channel.map(FileChannel.MapMode.READ_WRITE, 0, file.length())
        for (start in 0..data.limit() - 8) {
            when (data.getInt(start)) {
                EXIF_BIG_ENDIAN -> data.blankExifPlace(start, ByteOrder.BIG_ENDIAN)
                EXIF_LITTLE_ENDIAN -> data.blankExifPlace(start, ByteOrder.LITTLE_ENDIAN)
                XMP -> data.blankXmpPlace(start)
            }
        }
    }
}

/** Exif consists of lists of entries: a tag, a type, a count, and the value or where it is. One entry leads to the list of the place. */
private fun ByteBuffer.blankExifPlace(start: Int, order: ByteOrder) {
    order(order)
    try {
        val main = exifEntries(start, getInt(start + 4))
        val place = main.firstOrNull { getShort(it) == PLACE_LIST }?.let { exifEntries(start, getInt(it + 8)) } ?: return
        if (place.any { getShort(it) !in 0..LAST_PLACE_TAG }) return
        for (entry in place) {
            val length = ExifTypeSizes.getOrElse(getShort(entry + 2).toInt()) { 0 } * getInt(entry + 4)
            if (length in 1..4) blank(entry + 8, 4) else if (length in 5..LONGEST_VALUE) blank(start + getInt(entry + 8), length)
        }
    } catch (_: IndexOutOfBoundsException) {
        // Only looked like it.
    } finally {
        order(ByteOrder.BIG_ENDIAN)
    }
}

private fun ByteBuffer.exifEntries(start: Int, offset: Int): List<Int> {
    val count = getShort(start + offset).toInt()
    return if (offset < 8 || count !in 1..500) emptyList() else List(count) { start + offset + 2 + it * 12 }
}

/** XMP is a text that some apps add, with the place written down a second time. */
private fun ByteBuffer.blankXmpPlace(start: Int) {
    val text = String(ByteArray(minOf(LONGEST_XMP, limit() - start)) { get(start + it) }, Charsets.ISO_8859_1).substringBefore("</x:xmpmeta>")
    for (match in XmpPlace.findAll(text)) match.groups[1]!!.range.forEach { put(start + it, ' '.code.toByte()) }
}

private fun ByteBuffer.blank(start: Int, length: Int) = repeat(length) { put(start + it, 0) }

/** Blanks where [video] was taken. An MP4 file has that in the box "moov", next to the pictures and not in between them. */
fun removePlaceFromVideo(video: File) {
    RandomAccessFile(video, "rw").use(::removePlace)
}

private fun removePlace(file: RandomAccessFile) {
    var start = 0L
    while (start + 16 <= file.length()) {
        file.seek(start)
        val shortSize = file.readInt().toLong() and 0xFFFFFFFFL
        val type = file.readInt()
        val rest = file.length() - start
        val size = (if (shortSize == 1L) file.readLong() else if (shortSize == 0L) rest else shortSize).coerceAtMost(rest)
        if (size < 8) return
        if (type == MOOV && size <= LARGEST_MOOV) {
            val moov = ByteArray(size.toInt())
            file.seek(start)
            file.readFully(moov)
            for (place in Iso6709.findAll(String(moov, Charsets.ISO_8859_1))) file.blank(start + place.range.first, place.value.length)
        }
        start += size
    }
}

private fun RandomAccessFile.blank(start: Long, length: Int) {
    seek(start)
    write(ByteArray(length))
}

private const val MOOV = 0x6D6F6F76
private const val LARGEST_MOOV = 64L * 1024 * 1024

/** Such as `+47.4979+019.0402+110.000/`, which is how both Android and iPhones write it. */
private val Iso6709 = Regex("""[+-]\d{2}\.\d{2,}[+-]\d{3}\.\d{2,}(?:[+-]\d+(?:\.\d+)?)?/?""")

private const val EXIF_BIG_ENDIAN = 0x4D4D002A
private const val EXIF_LITTLE_ENDIAN = 0x49492A00
private const val PLACE_LIST = 0x8825.toShort()
private const val LAST_PLACE_TAG = 31
private const val LONGEST_VALUE = 4096
private val ExifTypeSizes = listOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)

/** The start of `<x:xmpmeta`. */
private const val XMP = 0x3C783A78
private const val LONGEST_XMP = 64 * 1024
private val XmpPlace = Regex("""exif:GPS\w+(?:="|='|>)([^"'<]+)""")
