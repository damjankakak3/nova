package hu.xtn.nova.protocol.media

import hu.xtn.nova.protocol.account.toHex
import hu.xtn.nova.protocol.chat.RemoteFile
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.UUID

class MediaRefused(val code: Int, what: String) : IOException("$what: HTTP $code") {
    /** Whether asking again is pointless. */
    val isFinal: Boolean get() = code in 400..499 && code != 408 && code != 429
}

/** Stores and fetches the files of messages. They are encrypted before they leave this device. */
class MediaServer(
    http: OkHttpClient,
    /** Returns a token for the server, but not the one that was refused. */
    private val token: suspend (refused: String?) -> String,
    private val profile: DeviceProfile,
    private val udid: ByteArray,
) {
    /** Redirects lead to another company's storage, which gets none of the headers meant for Viber. */
    private val http = http.newBuilder().followRedirects(false).build()

    /**
     * Uploads [file], and a [thumbnail] larger than the one inside the message for videos. [scratch] is a file
     * to keep the encrypted version in meanwhile.
     */
    suspend fun upload(
        file: File,
        kind: FileKind,
        scratch: File,
        thumbnail: ByteArray? = null,
        isForCommunity: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ): RemoteFile = try {
        val encrypted = runInterruptible(Dispatchers.IO) {
            file.inputStream().use { input -> scratch.outputStream().use { MediaCipher.encrypt(input, it) } }
        }
        val sealedThumbnail = ByteArrayOutputStream()
        val encryptedThumbnail = thumbnail?.let { MediaCipher.encrypt(it.inputStream(), sealedThumbnail) }

        val url = url(UPLOAD_HOST, kind.path) {
            describe(kind, isForCommunity)
            addQueryParameter("flsz", "${scratch.length()}")
            addQueryParameter("cksm", encrypted.md5)
            if (encryptedThumbnail != null) {
                addQueryParameter("fltp", "jpg")
                addQueryParameter("flsz", "${sealedThumbnail.size()}")
                addQueryParameter("cksm", encryptedThumbnail.md5)
                addQueryParameter("vrnt", LARGE_THUMBNAIL)
            }
        }
        val media = authorized("ALLOC", url) { response ->
            if (!response.isSuccessful) throw MediaRefused(response.code, "no place for the file")
            json.decodeFromString<Allocation>(response.body!!.string()).media
        }
        send(media.upload, FileBody(scratch, onProgress))
        val hasThumbnail = encryptedThumbnail != null && media.thumbnailUpload != null
        if (hasThumbnail) send(media.thumbnailUpload!!, FileBody(sealedThumbnail.toByteArray()))
        RemoteFile(
            objectId = media.objectId.toLongId(),
            key = encrypted.key,
            size = file.length(),
            kind = kind,
            hash = encrypted.md5,
            thumbnailKey = encryptedThumbnail?.key.takeIf { hasThumbnail },
        )
    } finally {
        scratch.delete()
    }

    /** Downloads [file] and decrypts it into [target], which is left alone if anything goes wrong. */
    suspend fun download(
        file: RemoteFile,
        target: File,
        isFromCommunity: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ) {
        val url = url(DOWNLOAD_HOST, file.kind.path) {
            describe(file.kind, isFromCommunity)
            addQueryParameter("dlid", file.downloadId)
        }
        store(target) { fetch(locate(url), it, file.key, file.size, onProgress) }
    }

    /** Downloads the photo of a person, group or community as a JPEG of 720 pixels. */
    suspend fun downloadPhoto(photoId: String, owner: PhotoOwner, target: File) {
        val url = url(DOWNLOAD_HOST, owner.path) {
            if (owner != PhotoOwner.PERSON) addQueryParameter("usag", "icon")
            addQueryParameter("fltp", "jpg")
            addQueryParameter("vrnt", PROFILE_PHOTO)
            addQueryParameter("dlid", photoId)
        }
        store(target) { fetch(locate(url), it) }
    }

    /** Asks where the file really is. */
    private suspend fun locate(url: HttpUrl): HttpUrl = authorized("GET", url) { response ->
        if (!response.isRedirect) throw MediaRefused(response.code, "the file is not available")
        response.request.url.resolve(response.header("Location").orEmpty()) ?: throw IOException("a redirect to nowhere")
    }

    private suspend fun store(target: File, write: suspend (partial: File) -> Unit) {
        val partial = File(target.path + ".part")
        try {
            write(partial)
            if (!partial.renameTo(target)) throw IOException("cannot store the file")
        } finally {
            partial.delete()
        }
    }

    private suspend fun fetch(
        location: HttpUrl,
        target: File,
        key: MediaKey? = null,
        expectedSize: Long = 0,
        onProgress: (Float) -> Unit = {},
        hops: Int = 0,
    ) {
        val next = execute(Request.Builder().url(location).build()) { response ->
            if (response.isRedirect && hops < MAX_REDIRECTS) return@execute response.request.url.resolve(response.header("Location").orEmpty())
            if (!response.isSuccessful) throw MediaRefused(response.code, "the file could not be downloaded")
            val body = response.body!!
            val size = body.contentLength().takeIf { it > 0 } ?: expectedSize
            val input = body.byteStream().counting { if (size > 0) onProgress((it.toFloat() / size).coerceAtMost(1f)) }
            target.outputStream().use { output ->
                if (key != null) MediaCipher.decrypt(input, output, key) else input.copyTo(output)
            }
            null
        }
        if (next != null) fetch(next, target, key, expectedSize, onProgress, hops + 1)
    }

    private suspend fun send(target: UploadTarget, body: RequestBody) {
        val request = Request.Builder().url(target.url).headers(target.headers()).method(target.method, body).build()
        execute(request) { if (!it.isSuccessful) throw MediaRefused(it.code, "the file was not stored") }
    }

    /** Calls Viber's own server, once more with a new token if it does not like the current one. */
    private suspend fun <T> authorized(method: String, url: HttpUrl, read: (Response) -> T): T {
        val first = token(null)
        return try {
            execute(request(method, url, first)) { if (it.code == 401) throw TokenRefused() else read(it) }
        } catch (_: TokenRefused) {
            execute(request(method, url, token(first)), read)
        }
    }

    private fun request(method: String, url: HttpUrl, token: String) = Request.Builder().url(url).method(method, null)
        .header("Authorization", "Bearer $token")
        .header("x-client-type", profile.role.system.lowercase())
        .header("x-client-os", "${profile.role.system}_${profile.osVersion}")
        .header("x-client-version", profile.role.appVersion)
        .header("x-request-id", UUID.randomUUID().toString())
        .build()

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T = try {
        runInterruptible(Dispatchers.IO) { http.newCall(request).execute().use(read) }
    } catch (failure: InterruptedIOException) {
        currentCoroutineContext().ensureActive() // cancelled rather than timed out
        throw failure
    }

    private fun HttpUrl.Builder.describe(kind: FileKind, isForCommunity: Boolean) {
        kind.type?.let { addQueryParameter("fltp", it) }
        if (isForCommunity || kind == FileKind.DOCUMENT) addQueryParameter("ispg", "$isForCommunity")
    }

    private fun url(host: String, path: String, more: HttpUrl.Builder.() -> Unit): HttpUrl {
        val url = "$host/media/$path".toHttpUrl().newBuilder().apply {
            addQueryParameter("rqvr", "1")
            addQueryParameter("udid", udid.toHex())
            addQueryParameter("sdcc", "0")
            addQueryParameter("vcpv", "51")
            // Android, also on a linked device: the server refuses large photos to computers.
            addQueryParameter("styp", "1")
            addQueryParameter("xuav", "${DeviceProfile.APP_VERSION}-0000000")
            addQueryParameter("xuat", "%08x".format(System.currentTimeMillis() / 1000) + randomBytes(4).toHex())
            more()
        }.build()
        // The server answers with HTTP 425 unless the parameters are in alphabetical order.
        return url.newBuilder().query(null).apply {
            for (name in url.queryParameterNames.sorted()) url.queryParameterValues(name).forEach { addQueryParameter(name, it) }
        }.build()
    }

    private class TokenRefused : IOException()

    @Serializable
    private class Allocation(@SerialName("Media") val media: Media)

    @Serializable
    private class Media(
        @SerialName("ObjectID") val objectId: JsonPrimitive,
        @SerialName("Upload") val upload: UploadTarget,
        @SerialName("UploadVariant") val thumbnailUpload: UploadTarget? = null,
    )

    /** Where to put a file, and the headers whose signature is part of the address. */
    @Serializable
    private class UploadTarget(
        @SerialName("Method") val method: String = "PUT",
        @SerialName("Url") val url: String,
        @SerialName("Signed") val signed: JsonObject = JsonObject(emptyMap()),
    ) {
        fun headers(): Headers = Headers.Builder().apply {
            val custom = signed["Custom"] as? JsonObject
            for ((name, value) in signed + custom.orEmpty()) if (value is JsonPrimitive) set(name, value.content)
        }.build()
    }

    private companion object {
        const val UPLOAD_HOST = "https://media.api.viber.com/api/v2"
        const val DOWNLOAD_HOST = "https://media.cdn.viber.com"
        const val LARGE_THUMBNAIL = "400"
        const val PROFILE_PHOTO = "720"
        const val MAX_REDIRECTS = 5
        val json = Json { ignoreUnknownKeys = true }

        /** Ids come as 16 hexadecimal digits or as a decimal number. */
        fun JsonPrimitive.toLongId(): Long {
            val isHex = content.length == 16 || content.any { it in 'a'..'f' || it in 'A'..'F' }
            return content.toULong(if (isHex) 16 else 10).toLong()
        }
    }
}

private val FileKind.path: String
    get() = when (this) {
        FileKind.PHOTO, FileKind.VIDEO -> "share_file"
        FileKind.SPEEX_VOICE -> "audio_file"
        FileKind.DOCUMENT -> "generic_file"
    }

private val PhotoOwner.path: String
    get() = when (this) {
        PhotoOwner.PERSON -> "user_photo"
        PhotoOwner.GROUP -> "group_chat"
        PhotoOwner.COMMUNITY -> "public_group"
    }

private val FileKind.type: String?
    get() = when (this) {
        FileKind.PHOTO -> "jpg"
        FileKind.VIDEO -> "mp4"
        FileKind.SPEEX_VOICE -> "speex"
        FileKind.DOCUMENT -> null
    }

/** An upload without a content type, because the storage accepts only signed headers. */
private class FileBody(
    private val length: Long,
    private val onProgress: (Float) -> Unit = {},
    private val open: () -> InputStream,
) : RequestBody() {
    constructor(file: File, onProgress: (Float) -> Unit) : this(file.length(), onProgress, { file.inputStream() })
    constructor(bytes: ByteArray) : this(bytes.size.toLong(), open = { bytes.inputStream() })

    override fun contentType() = null
    override fun contentLength() = length
    override fun writeTo(sink: BufferedSink) = open().use { input ->
        input.counting { onProgress(it.toFloat() / length) }.copyTo(sink.outputStream(), bufferSize = 64 * 1024)
        Unit
    }
}

private fun InputStream.counting(onRead: (total: Long) -> Unit) = object : FilterInputStream(this) {
    private var total = 0L

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, length).also { if (it > 0) onRead(total.plus(it).also { sum -> total = sum }) }
}
