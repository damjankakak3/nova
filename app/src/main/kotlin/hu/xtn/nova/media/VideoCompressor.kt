package hu.xtn.nova.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.media.Thumbnails.use
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class VideoSize(val width: Int, val height: Int, val durationMs: Long)

/** Makes videos small enough to send, in a format every phone can play. */
class VideoCompressor(private val context: Context, private val settings: SettingsStore) {
    private val quality get() = settings.settings.value.mediaQuality

    fun measure(video: File): VideoSize? = MediaMetadataRetriever().use { retriever ->
        try {
            retriever.setDataSource(video.path)
        } catch (_: RuntimeException) {
            return null // not a video
        }
        fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0
        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        val isTurned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
        val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
        if (width == 0) null else if (isTurned) VideoSize(height, width, duration) else VideoSize(width, height, duration)
    }

    /** Whether [video] would be a waste of data if it was sent as it is. */
    fun isWorthIt(video: File, size: VideoSize): Boolean =
        size.durationMs > 0 && (video.length() * 8_000 / size.durationMs > quality.videoBitrate * 8 / 5 || min(size.width, size.height) > max(1080, quality.videoSide))

    suspend fun compress(video: File, size: VideoSize, target: File, onProgress: (Float) -> Unit) {
        val bitrate = min(quality.videoBitrate, SIZE_LIMIT * 8_000 / size.durationMs.coerceAtLeast(1) - AUDIO_BITRATE)
        if (bitrate < LOWEST_BITRATE) throw FileTooLarge()
        val side = min(min(size.width, size.height), if (bitrate >= 1_200_000) quality.videoSide else 480)
        val height = size.height * side / min(size.width, size.height) / 2 * 2
        withContext(Dispatchers.Main) { export(video, height, bitrate.toInt(), target, onProgress) }
    }

    @OptIn(UnstableApi::class)
    private suspend fun export(video: File, height: Int, bitrate: Int, target: File, onProgress: (Float) -> Unit) = coroutineScope {
        val effects = listOf<Effect>(FrameDropEffect.createDefaultFrameDropEffect(30f), Presentation.createForHeight(height))
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(video))).setEffects(Effects(emptyList(), effects)).build()
        val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .build()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoders)
            .build()
        val watching = launch { watch(transformer, onProgress) }
        transformer.await(composition, target)
        watching.cancel()
    }

    @OptIn(UnstableApi::class)
    private suspend fun Transformer.await(composition: Composition, target: File) = suspendCancellableCoroutine { continuation ->
        addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) = continuation.resume(Unit)
            override fun onError(composition: Composition, result: ExportResult, failure: ExportException) =
                continuation.resumeWithException(IOException("the video cannot be compressed", failure))
        })
        start(composition, target.path)
        continuation.invokeOnCancellation { ContextCompat.getMainExecutor(context).execute { cancel() } }
    }

    /** A transformer does not tell how far it is, it has to be asked. */
    @OptIn(UnstableApi::class)
    private suspend fun watch(transformer: Transformer, onProgress: (Float) -> Unit) {
        val holder = ProgressHolder()
        while (true) {
            val isKnown = transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE
            onProgress(if (isKnown) holder.progress / 100f else 0f)
            delay(PROGRESS_INTERVAL_MS)
        }
    }

    private companion object {
        const val LOWEST_BITRATE = 200_000L
        const val SIZE_LIMIT = 90L * 1024 * 1024
        const val AUDIO_BITRATE = 160_000L
        const val PROGRESS_INTERVAL_MS = 300L
    }
}
