package hu.xtn.nova.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

/** The small pictures that travel inside messages and are shown until the real ones are there. */
object Thumbnails {
    private const val MAX_BYTES = 10 * 1024
    private const val MAX_SIDE = 320
    private const val LARGE_SIDE = 640

    /** Makes a JPEG that is small enough for a message. */
    fun small(picture: Bitmap): ByteArray {
        var scaled = picture.fitting(MAX_SIDE)
        while (true) {
            for (quality in 75 downTo 35 step 10) scaled.toJpeg(quality).let { if (it.size <= MAX_BYTES) return it }
            scaled = scaled.fitting(max(scaled.width, scaled.height) * 3 / 4)
        }
    }

    /** Makes the larger preview that is uploaded next to a video. */
    fun large(picture: Bitmap): ByteArray = picture.fitting(LARGE_SIDE).toJpeg(80)

    fun firstFrame(video: File): Bitmap? = MediaMetadataRetriever().use { it.setDataSource(video.path); it.getFrameAtTime(0) }

    fun Bitmap.toJpeg(quality: Int): ByteArray =
        ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun Bitmap.fitting(side: Int): Bitmap {
        val factor = side.toFloat() / max(width, height)
        if (factor >= 1) return this
        return scale((width * factor).toInt().coerceAtLeast(1), (height * factor).toInt().coerceAtLeast(1))
    }

    /** `MediaMetadataRetriever` can only be closed like this since Android 10. */
    inline fun <T> MediaMetadataRetriever.use(block: (MediaMetadataRetriever) -> T): T = try {
        block(this)
    } finally {
        release()
    }
}
