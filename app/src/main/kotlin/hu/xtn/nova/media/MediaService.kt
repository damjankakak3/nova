package hu.xtn.nova.media

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.connection.Awake
import hu.xtn.nova.data.AutoDownload
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.OutboxEntry
import hu.xtn.nova.data.PendingAction
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.RemoteFile
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.protocol.chat.withFile
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.media.FileKind
import hu.xtn.nova.protocol.media.MediaRefused
import hu.xtn.nova.protocol.media.MediaServer
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** How far the up- or download of a message's file is. */
sealed interface Transfer {
    /** A video may be made smaller before it is uploaded. [progress] is that of the current step. */
    data class Running(val progress: Float, val isCompressing: Boolean = false) : Transfer
    data object Failed : Transfer
}

/** Uploads the files of messages that wait to be sent, and downloads those of received ones. */
class MediaService(
    context: Context,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val server: MediaServer,
    private val files: MediaFiles,
    private val videos: VideoCompressor,
    private val settings: SettingsStore,
    private val awake: Awake,
    private val scope: CoroutineScope,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val messages = database.messages()
    private val outbox = database.outbox()
    private val slots = Semaphore(permits = 3)
    private val downloads = ConcurrentHashMap<Long, Job>()
    private val _transfers = MutableStateFlow(emptyMap<Long, Transfer>())

    /** By message id. Files that are neither here nor on the phone have not been asked for. */
    val transfers: StateFlow<Map<Long, Transfer>> = _transfers.asStateFlow()

    fun start(arrivals: Flow<Message>) {
        scope.launch { arrivals.collect(::autoDownload) }
        scope.launch {
            client.state.collectLatest { if (it is ConnectionState.Online) uploadWaiting() }
        }
    }

    private suspend fun uploadWaiting() = coroutineScope {
        val uploads = HashMap<Long, Job>()
        outbox.observeUploads().collect { entries ->
            val waiting = entries.associateBy { it.id }
            (uploads.keys - waiting.keys).forEach { uploads.remove(it)?.cancel() }
            (waiting - uploads.keys).forEach { (id, entry) -> uploads[id] = launch { upload(entry) } }
        }
    }

    private suspend fun upload(entry: OutboxEntry) {
        val isForCommunity = database.chats().find(entry.chatId)?.isCommunity == true
        var failures = 0
        while (true) {
            // Read anew each time, as a video that has been made smaller is not to be done again.
            val message = messages.find((entry.action as PendingAction.SendMessage).messageId) ?: return outbox.remove(entry.id)
            try {
                track(message.id) { report -> slots.withPermit { upload(message, isForCommunity, report) } }
                outbox.setReady(entry.id)
                return
            } catch (failure: IOException) {
                Log.i("Nova", "an upload failed", failure)
                val file = files.find(message.localFile)
                val isFinal = failure is FileTooLarge || failure is MediaRefused && failure.isFinal
                if (isFinal || file == null || file.length() == 0L) return giveUp(entry, message)
                delay(RETRY_DELAYS_MS[failures++.coerceAtMost(RETRY_DELAYS_MS.lastIndex)])
            }
        }
    }

    private suspend fun upload(message: Message, isForCommunity: Boolean, report: (Transfer.Running) -> Unit) {
        val current = compressed(message) { report(Transfer.Running(it, isCompressing = true)) }
        report(Transfer.Running(0f))
        val local = files[checkNotNull(current.localFile)]
        val file = checkNotNull(current.content.remoteFile)
        val thumbnail = if (file.kind == FileKind.VIDEO) withContext(Dispatchers.IO) { Thumbnails.firstFrame(local)?.let(Thumbnails::large) } else null
        val uploaded = server.upload(local, file.kind, files.scratch(), thumbnail, isForCommunity) { report(Transfer.Running(it)) }
        messages.updateContent(message.id, current.content.withFile(uploaded.copy(name = file.name)))
    }

    /** Replaces the video of [message] by a smaller one if that is worth it. */
    private suspend fun compressed(message: Message, onProgress: (Float) -> Unit): Message {
        val content = message.content as? MessageContent.Video ?: return message
        val original = files[checkNotNull(message.localFile)]
        val size = withContext(Dispatchers.IO) { videos.measure(original) }
        if (size == null || !videos.isWorthIt(original, size)) return message
        val name = files.newName("mp4")
        try {
            videos.compress(original, size, files[name], onProgress)
        } catch (failure: IOException) {
            if (original.length() > MAX_DOCUMENT_SIZE) throw FileTooLarge()
            Log.w("Nova", "a video is sent as it is", failure)
            return message
        }
        val smaller = videos.measure(files[name]) ?: return message
        val updated = content.copy(content.file.copy(size = files[name].length()), width = smaller.width, height = smaller.height)
        database.withTransaction {
            messages.updateContent(message.id, updated)
            messages.setLocalFile(message.id, name)
        }
        return message.copy(content = updated, localFile = name)
    }

    private suspend fun giveUp(entry: OutboxEntry, message: Message) = database.withTransaction {
        outbox.remove(entry.id)
        messages.setStatus(message.id, MessageStatus.FAILED)
    }

    /** Fetches a file that the user's settings allow to be fetched without asking. */
    fun autoDownload(message: Message) {
        val file = message.content.remoteFile ?: return
        val isLarge = message.content is MessageContent.Video || message.content is MessageContent.Document
        val chosen = settings.settings.value.run { if (isLarge) autoDownloadLarge else autoDownload }
        val isAllowed = when (chosen) {
            AutoDownload.ALWAYS -> true
            AutoDownload.WIFI -> !connectivity.isActiveNetworkMetered
            AutoDownload.NEVER -> false
        }
        if (isAllowed && (isLarge || file.size <= AUTO_DOWNLOAD_LIMIT) && transfers.value[message.id] == null) download(message)
    }

    fun download(message: Message) {
        val file = message.content.remoteFile?.takeIf { it.downloadId.isNotEmpty() } ?: return
        if (files.find(message.localFile) != null || transfers.value[message.id] is Transfer.Running) return
        val job = scope.launch { fetch(message, file) }
        downloads[message.id] = job
        job.invokeOnCompletion { downloads.remove(message.id, job) }
    }

    /** Stops the up- or download of the file of [message]. One that was to be sent stays unsent. */
    fun cancel(message: Message) {
        downloads[message.id]?.cancel()
        scope.launch {
            val upload = outbox.observeUploads().first().find { (it.action as? PendingAction.SendMessage)?.messageId == message.id }
            if (upload != null) giveUp(upload, message)
        }
    }

    /** Downloads the file of [message]. Returns the message with its file, or null if that failed. */
    suspend fun fetch(message: Message): Message? = message.content.remoteFile?.let { fetch(message, it) }

    private suspend fun fetch(message: Message, file: RemoteFile): Message? = try {
        track(message.id) { report -> slots.withPermit { download(message, file) { report(Transfer.Running(it)) } } }
        messages.find(message.id)
    } catch (failure: IOException) {
        Log.i("Nova", "a download failed", failure)
        null
    } catch (failure: DecryptionFailed) {
        Log.w("Nova", "a download cannot be read", failure)
        null
    }

    private suspend fun download(message: Message, file: RemoteFile, onProgress: (Float) -> Unit) {
        val name = files.newName(message.content.extension())
        val isFromCommunity = database.chats().find(message.chatId)?.isCommunity == true
        server.download(file, files[name], isFromCommunity, onProgress)
        addWaveform(message, files[name])
        messages.setLocalFile(message.id, name)
    }

    /** Some apps send voice messages without a waveform. */
    private suspend fun addWaveform(message: Message, file: File) {
        val voice = (message.content as? MessageContent.Voice)?.takeIf { it.waveform.isEmpty() } ?: return
        val waveform = withContext(Dispatchers.IO) { AudioLevels.read(file) }
        if (waveform.isNotEmpty()) messages.updateContent(message.id, voice.copy(waveform = waveform))
    }

    /** The file of [photo], from the cache or from the server. */
    suspend fun photo(photo: ViberPhoto): File = files.photo(photo.id).also { file ->
        if (file.exists()) return@also
        try {
            server.downloadPhoto(photo.id, photo.owner, file)
        } catch (failure: IOException) {
            Log.i("Nova", "no photo of a ${photo.owner.name.lowercase()}", failure)
            throw failure
        }
    }

    private suspend fun track(messageId: Long, transfer: suspend (report: (Transfer.Running) -> Unit) -> Unit) {
        fun set(state: Transfer?) = _transfers.update { if (state == null) it - messageId else it + (messageId to state) }
        set(Transfer.Running(0f))
        try {
            awake.during { transfer(::set) }
            set(null)
        } catch (failure: IOException) {
            set(Transfer.Failed)
            throw failure
        } catch (failure: DecryptionFailed) {
            set(Transfer.Failed)
            throw failure
        } finally {
            _transfers.update { if (it[messageId] is Transfer.Running) it - messageId else it }
        }
    }

    private fun MessageContent.extension() = when (this) {
        is MessageContent.Photo -> "jpg"
        is MessageContent.Video, is MessageContent.VideoNote -> "mp4"
        is MessageContent.Voice -> "m4a"
        is MessageContent.Gif -> "gif"
        else -> remoteFile?.name.orEmpty().substringAfterLast('.', "")
    }

    private companion object {
        val RETRY_DELAYS_MS = longArrayOf(5_000, 15_000, 60_000, 300_000)
        const val AUTO_DOWNLOAD_LIMIT = 16L * 1024 * 1024
    }
}
