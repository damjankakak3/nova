package hu.xtn.nova.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** How loud a recording is over time, as bar heights from 0 to 100. */
object AudioLevels {
    private const val BARS = 36
    private const val TIMEOUT_US = 10_000L

    /** Quiet speech should be visible too, hence the root. */
    fun loudness(amplitude: Int): Int = (sqrt(amplitude / 32_767f) * 100).toInt().coerceIn(0, 100)

    fun waveform(levels: List<Int>): List<Int> = if (levels.size <= BARS) levels
    else List(BARS) { bar -> levels.subList(bar * levels.size / BARS, (bar + 1) * levels.size / BARS).max() }

    /** The waveform of [file], or an empty list if this phone cannot decode it. Takes a moment. */
    fun read(file: File): List<Int> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).mime.startsWith("audio/") } ?: return emptyList()
            extractor.selectTrack(track)
            waveform(decode(extractor, extractor.getTrackFormat(track)))
        } catch (_: IOException) {
            emptyList()
        } catch (_: IllegalStateException) {
            emptyList() // the codec gave up on a damaged file
        } finally {
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, format: MediaFormat): List<Int> {
        val levels = mutableListOf<Int>()
        val codec = MediaCodec.createDecoderByType(format.mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var isFed = false
            while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                if (!isFed) isFed = codec.feed(extractor)
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index < 0) continue
                if (info.size > 0) levels += loudness(codec.peak(index))
                codec.releaseOutputBuffer(index, false)
            }
        } finally {
            codec.release()
        }
        return levels
    }

    /** Hands the next packet to the decoder. Returns whether that was the end of the file. */
    private fun MediaCodec.feed(extractor: MediaExtractor): Boolean {
        val index = dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return false
        val size = extractor.readSampleData(checkNotNull(getInputBuffer(index)), 0)
        queueInputBuffer(index, 0, maxOf(size, 0), maxOf(extractor.sampleTime, 0), if (size < 0) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
        extractor.advance()
        return size < 0
    }

    private fun MediaCodec.peak(index: Int): Int {
        val samples = checkNotNull(getOutputBuffer(index)).order(ByteOrder.nativeOrder()).asShortBuffer()
        var peak = 0
        while (samples.hasRemaining()) peak = maxOf(peak, abs(samples.get().toInt()))
        return peak
    }

    private val MediaFormat.mime get() = getString(MediaFormat.KEY_MIME).orEmpty()
}
