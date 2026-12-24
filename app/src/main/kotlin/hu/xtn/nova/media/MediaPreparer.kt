package hu.xtn.nova.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.media.Thumbnails.toJpeg
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.RemoteFile
import hu.xtn.nova.protocol.media.FileKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file that is ready to be sent: [localFile] is its name in [MediaFiles]. */
class Attachment(val content: MessageContent, val localFile: String, val thumbnail: ByteArray? = null)

/** Turns what the user picked into something to send. The pick itself is copied, as it may not stay readable. */
class MediaPreparer(
    private val context: Context,
    private val files: MediaFiles,
    private val videos: VideoCompressor,
    private val settings: SettingsStore,
) {

    suspend fun prepare(uri: Uri, caption: String = ""): Attachment = reading {
        val type = context.contentResolver.getType(uri).orEmpty()
        when {
            type == "image/gif" -> gif(uri)
            type.startsWith("image/") -> photo(uri, caption)
            type.startsWith("video/") -> video(uri, caption) ?: document(uri)
            else -> document(uri)
        }
    }

    /** Leaves the file as it is, even if it is a photo. */
    suspend fun prepareFile(uri: Uri): Attachment = reading { document(uri) }

    private suspend fun reading(prepare: suspend () -> Attachment): Attachment = withContext(Dispatchers.IO) {
        try {
            prepare()
        } catch (failure: SecurityException) {
            throw IOException("the app that shared the file has taken it back", failure)
        }
    }

    /** Photos are always encoded anew. That turns them upright and removes the place where they were taken. */
    private suspend fun photo(uri: Uri, caption: String): Attachment {
        val picture = decode(uri, settings.settings.value.mediaQuality.photoSide)
        val name = files.newName("jpg")
        files[name].writeBytes(picture.toJpeg(PHOTO_QUALITY))
        val file = RemoteFile(name = displayName(uri).substringBeforeLast('.') + ".jpg", size = files[name].length(), kind = FileKind.PHOTO)
        return Attachment(MessageContent.Photo(file, caption, picture.width, picture.height), name, Thumbnails.small(picture))
    }

    private suspend fun gif(uri: Uri): Attachment {
        val name = copy(uri, "gif")
        val picture = decode(Uri.fromFile(files[name]), MAX_GIF_SIDE)
        val file = RemoteFile(name = displayName(uri), size = files[name].length(), kind = FileKind.DOCUMENT)
        return Attachment(MessageContent.Gif(file = file, width = picture.width, height = picture.height), name, Thumbnails.small(picture))
    }

    private fun video(uri: Uri, caption: String): Attachment? {
        val name = copy(uri, "mp4").also { removePlace(files[it], "video/") }
        val size = videos.measure(files[name]) ?: return null
        val file = RemoteFile(name = displayName(uri).substringBeforeLast('.') + ".mp4", size = files[name].length(), kind = FileKind.VIDEO)
        val content = MessageContent.Video(file, caption, size.durationMs, size.width, size.height)
        return Attachment(content, name, Thumbnails.firstFrame(files[name])?.let(Thumbnails::small))
    }

    /** Files are sent as they are, but nobody expects a photo or video to tell where it was taken. */
    private fun document(uri: Uri): Attachment {
        val displayName = displayName(uri)
        val extension = displayName.substringAfterLast('.', "")
        val name = copy(uri, extension)
        removePlace(files[name], MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase()).orEmpty())
        val size = files[name].length()
        if (size > MAX_DOCUMENT_SIZE) {
            files[name].delete()
            throw FileTooLarge()
        }
        return Attachment(MessageContent.Document(RemoteFile(name = displayName, size = size)), name)
    }

    /** Prepares a video note that was recorded into [localFile]. */
    fun videoNote(localFile: String): Attachment {
        val size = videos.measure(files[localFile]) ?: throw IOException("the recording is empty")
        val file = RemoteFile(name = localFile, size = files[localFile].length(), kind = FileKind.VIDEO)
        val thumbnail = Thumbnails.firstFrame(files[localFile])?.let(Thumbnails::small)
        return Attachment(MessageContent.VideoNote(file, size.durationMs), localFile, thumbnail)
    }

    fun voice(recording: Recording): Attachment {
        val file = RemoteFile(name = recording.localFile, size = files[recording.localFile].length())
        return Attachment(MessageContent.Voice(file, recording.durationMs, recording.waveform), recording.localFile)
    }

    private suspend fun decode(uri: Uri, maxSide: Int): Bitmap {
        val request = ImageRequest.Builder(context).data(uri).size(maxSide).precision(Precision.INEXACT).allowHardware(false).build()
        return when (val result = context.imageLoader.execute(request)) {
            is SuccessResult -> result.image.toBitmap()
            is ErrorResult -> throw IOException("the picture cannot be read", result.throwable)
        }
    }

    private fun removePlace(file: File, type: String) {
        try {
            if (type.startsWith("image/")) removePlaceFromPhoto(file)
            if (type.startsWith("video/")) removePlaceFromVideo(file)
        } catch (failure: IOException) {
            Log.w("Nova", "a file does not have the format its name says", failure)
        }
    }

    private fun copy(uri: Uri, extension: String): String {
        val name = files.newName(extension)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("the file cannot be read")
        input.use { from -> files[name].outputStream().use { from.copyTo(it) } }
        return name
    }

    private fun displayName(uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.let { File(it).name } ?: "file"
        if ('.' in name) return name
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri))
        return if (extension == null) name else "$name.$extension"
    }

    private companion object {
        const val MAX_GIF_SIDE = 1024
        const val PHOTO_QUALITY = 87
    }
}

const val MAX_DOCUMENT_SIZE = 100L * 1024 * 1024

class FileTooLarge : IOException("the file is too large to send")
