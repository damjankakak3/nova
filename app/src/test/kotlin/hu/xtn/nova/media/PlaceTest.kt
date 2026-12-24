package hu.xtn.nova.media

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.ByteBuffer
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
}
