package hu.xtn.nova.protocol.media

import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.transport.DeviceProfile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.random.Random

class MediaServerTest {
    @TempDir
    lateinit var directory: File

    private val storage = HashMap<String, ByteArray>()
    private val requests = mutableListOf<Request>()
    private var acceptedToken = "fresh"

    /** Behaves like Viber's media server and the storage behind it. */
    private val fakeServer = Interceptor { chain ->
        val request = chain.request().also { requests += it }
        fun answer(code: Int, body: ByteArray = ByteArray(0), location: String? = null) = Response.Builder()
            .request(request).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody())
            .apply { if (location != null) header("Location", location) }.build()

        when {
            request.url.host.endsWith("viber.com") && request.header("Authorization") != "Bearer $acceptedToken" -> answer(401)
            request.method == "ALLOC" -> answer(200, ALLOCATION.toByteArray())
            request.url.host.endsWith("viber.com") -> answer(302, location = "https://storage.example/file")
            request.method == "PUT" -> {
                storage[request.url.encodedPath] = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
                answer(200)
            }
            else -> answer(200, storage.getValue(request.url.encodedPath))
        }
    }

    private val profile = DeviceProfile("Phone", "15", "session", ByteArray(32), ByteArray(32), ByteArray(32))
    private val server = MediaServer(
        OkHttpClient.Builder().addInterceptor(fakeServer).build(),
        token = { refused -> if (refused == null) "stale" else "fresh" },
        profile, udid = ByteArray(20),
    )
    private val original = Random(1).nextBytes(200_000)

    private fun file(name: String) = File(directory, name)

    @Test
    fun `a file comes back as it was sent`() = runTest {
        val progress = mutableListOf<Float>()
        val source = file("source").apply { writeBytes(original) }
        val uploaded = server.upload(source, FileKind.VIDEO, file("scratch"), thumbnail = byteArrayOf(1, 2, 3)) { progress += it }

        assertEquals(0x0123456789abcdefL, uploaded.objectId)
        assertEquals(1f, progress.last())
        assertFalse(storage.getValue("/file").contentEquals(original))
        assertEquals(3, storage.getValue("/thumbnail").size)
        assertTrue(uploaded.thumbnailKey != null)
        assertFalse(file("scratch").exists())

        val target = file("target")
        server.download(uploaded.copy(downloadId = "id"), target)
        assertArrayEquals(original, target.readBytes())
    }

    @Test
    fun `the storage gets the signed headers and nothing else`() = runTest {
        server.upload(file("source").apply { writeBytes(original) }, FileKind.DOCUMENT, file("scratch"))
        val upload = requests.single { it.method == "PUT" }
        assertEquals("signed", upload.header("x-amz-meta"))
        assertEquals("md5", upload.header("Content-MD5"))
        assertNull(upload.header("Authorization"))
        assertNull(upload.body!!.contentType())
        assertEquals("false", requests.first { it.method == "ALLOC" }.url.queryParameter("ispg"))
    }

    @Test
    fun `the parameters are in the order the server insists on`() = runTest {
        server.upload(file("source").apply { writeBytes(original) }, FileKind.PHOTO, file("scratch"))
        for (owner in PhotoOwner.entries) server.downloadPhoto("photo", owner, file("photo"))
        val asked = requests.filter { it.url.host.endsWith("viber.com") }
        assertEquals(setOf("ALLOC", "GET"), asked.map { it.method }.toSet())
        for (request in asked) {
            val names = request.url.query!!.split('&').map { it.substringBefore('=') }
            assertEquals(names.sorted(), names)
        }
    }

    @Test
    fun `the photos of people, groups and communities are in different places`() = runTest {
        storage["/file"] = original
        for (owner in PhotoOwner.entries) server.downloadPhoto("photo", owner, file("photo"))
        val asked = requests.filter { it.url.host.endsWith("viber.com") }.map { it.url.encodedPath to it.url.queryParameter("usag") }.distinct()
        assertEquals(listOf("/media/user_photo" to null, "/media/group_chat" to "icon", "/media/public_group" to "icon"), asked)
        assertArrayEquals(original, file("photo").readBytes())
    }

    @Test
    fun `a file that was tampered with is not kept`() = runTest {
        val uploaded = server.upload(file("source").apply { writeBytes(original) }, FileKind.PHOTO, file("scratch"))
        storage.getValue("/file")[1000]++
        val target = file("target")
        assertThrows<DecryptionFailed> { runBlocking { server.download(uploaded.copy(downloadId = "id"), target) } }
        assertEquals(listOf("source"), directory.list()!!.toList())
    }

    @Test
    fun `gives up when a new token is refused as well`() = runTest {
        acceptedToken = "another"
        val source = file("source").apply { writeBytes(original) }
        val failure = assertThrows<MediaRefused> { runBlocking { server.upload(source, FileKind.PHOTO, file("scratch")) } }
        assertEquals(401, failure.code)
        assertEquals(2, requests.size)
    }

    private companion object {
        const val ALLOCATION = """{"Media": {"ObjectID": "0123456789abcdef", "Expires": "never",
            "Upload": {"Method": "PUT", "Url": "https://storage.example/file",
                "Signed": {"Content-MD5": "md5", "Custom": {"x-amz-meta": "signed"}}},
            "UploadVariant": {"Method": "PUT", "Url": "https://storage.example/thumbnail", "Signed": {}}}}"""
    }
}
