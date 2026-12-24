package hu.xtn.nova.media

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertContentEquals

class PlaceTest {
    @TempDir
    lateinit var folder: File

    private fun box(type: String, vararg parts: ByteArray, isLong: Boolean = false): ByteArray {
        val content = parts.fold(ByteArray(0), ByteArray::plus)
        val header = ByteBuffer.allocate(if (isLong) 16 else 8).putInt(if (isLong) 1 else 8 + content.size).put(type.toByteArray(Charsets.ISO_8859_1))
        if (isLong) header.putLong(16L + content.size)
        return header.array() + content
    }

    private fun assertBlanked(place: String, isLong: Boolean = false) {
        fun video(place: ByteArray) = box("ftyp", "isom".toByteArray()) +
            box("mdat", "+47.4979+019.0402/".toByteArray(), isLong = isLong) +
            box("moov", box("mvhd", ByteArray(20) { it.toByte() }), box("udta", box("\u00A9xyz", byteArrayOf(0, 18, 21, 7), place))) +
            box("free", ByteArray(3))
        val file = File(folder, "video.mp4").apply { writeBytes(video(place.toByteArray())) }
        removePlaceFromVideo(file)
        assertContentEquals(video(ByteArray(place.length)), file.readBytes())
    }

    @Test
    fun `videos of Android and of iPhones lose their place and nothing else`() {
        assertBlanked("+47.4979+019.0402/")
        assertBlanked("-33.8568+151.2153+004.000/", isLong = true)
    }

    @Test
    fun `files that are no videos stay as they are`() {
        for (bytes in listOf(ByteArray(0), ByteArray(40), "moov +47.4979+019.0402/ is just a text".toByteArray())) {
            val file = File(folder, "file").apply { writeBytes(bytes) }
            removePlaceFromVideo(file)
            assertContentEquals(bytes, file.readBytes())
        }
    }

    /** Exif data with the name of the camera and a latitude, whose values are [reference] and [degrees]. */
    private fun exif(order: ByteOrder, reference: ByteArray, degrees: ByteArray): ByteArray {
        val data = ByteBuffer.allocate(68 + degrees.size).order(order)
        fun entry(tag: Int, type: Int, count: Int, value: ByteArray) = data.putShort(tag.toShort()).putShort(type.toShort()).putInt(count).put(value)
        fun offset(value: Int) = ByteBuffer.allocate(4).order(order).putInt(value).array()
        data.put(if (order == ByteOrder.BIG_ENDIAN) "MM".toByteArray() else "II".toByteArray()).putShort(42).putInt(8)
        data.putShort(2)
        entry(0x010F, 2, 4, byteArrayOf(67, 97, 109, 0))
        entry(0x8825, 4, 1, offset(38))
        data.putInt(0).putShort(2)
        entry(1, 2, 2, reference)
        entry(2, 5, 3, offset(68))
        return data.putInt(0).put(degrees).array()
    }

    @Test
    fun `photos lose their place and nothing else`() {
        fun photo(reference: ByteArray, degrees: ByteArray, xmp: String) = "junk Exif".toByteArray() +
            exif(ByteOrder.BIG_ENDIAN, reference, degrees) + "MM\u0000*II*\u0000 II".toByteArray(Charsets.ISO_8859_1) +
            """<x:xmpmeta exif:GPSLatitude="$xmp" exif:Make='Cam'><exif:GPSLongitude>$xmp</exif:GPSLongitude></x:xmpmeta> exif:GPS="1"""".toByteArray() +
            exif(ByteOrder.LITTLE_ENDIAN, reference, degrees)
        val file = File(folder, "photo.heic").apply { writeBytes(photo("N\u0000\u0000\u0000".toByteArray(), ByteArray(24) { 7 }, "47,29.9N")) }
        removePlaceFromPhoto(file)
        assertContentEquals(photo(ByteArray(4), ByteArray(24), " ".repeat(8)), file.readBytes())
    }

    @Test
    fun `an empty photo is no problem`() {
        val file = File(folder, "photo.jpg").apply { writeBytes(ByteArray(0)) }
        removePlaceFromPhoto(file)
        assertContentEquals(ByteArray(0), file.readBytes())
    }
}
