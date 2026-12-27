package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.account.RegistrationRefused
import hu.xtn.nova.protocol.account.toHex
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.crypto.salsa20
import hu.xtn.nova.protocol.crypto.sha256
import hu.xtn.nova.protocol.e2e.PreKeyStockRequest
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceRole
import hu.xtn.nova.protocol.transport.FakeServer
import hu.xtn.nova.protocol.transport.ServerAddress
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.buildBytes
import hu.xtn.nova.protocol.wire.frame
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DeviceLinkingTest {
    private val requests = mutableListOf<Pair<String, String>>()
    private val received = CopyOnWriteArrayList<Int>()
    private val deviceKey = ByteArray(32) { it.toByte() }
    private val identity = KeyPair.generate()
    private lateinit var code: String

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val function = request.url.queryParameter("function")!!
        requests += function to Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        val more = if (function == "ActivateUser") "<DeviceKey>${deviceKey.toHex()}</DeviceKey><MID>member</MID>" else ""
        val answer = "<${function}Response><Status>1</Status><QRCodeTTL>600</QRCodeTTL>$more</${function}Response>"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("").body(answer.toResponseBody()).build()
    }.build()

    private val waiting = FakeServer(DeviceCredentials.unlinked(ByteArray(20)), role = DeviceRole.LINKED)
    private val linked = FakeServer(DeviceCredentials(ByteArray(20), deviceKey, "member"), role = DeviceRole.LINKED)

    private val linking = DeviceLinking(
        http, "Nova Phone & Co", listOf(waiting, linked).map { ServerAddress("127.0.0.1", it.port) },
    ) { _, _ -> }

    /** What the phone sends to the key in the code. */
    private fun seal(text: ByteArray, nonce: String): ByteArray {
        val encoded = code.substringAfter("&k=").substringBefore("&").replace('.', '=')
        val oneTime = KeyPair.generate()
        val secret = sha256(oneTime.agree(Base64.getUrlDecoder().decode(encoded)))
        val number = nonce.reversed().fold(0L) { sum, char -> sum shl 8 or char.code.toLong() }
        val ciphertext = salsa20(secret, number, text)
        return oneTime.public + ciphertext + hmacSha256(secret, ciphertext)
    }

    private fun approval(sealedCode: ByteArray, plainCode: String) = frame(296) {
        raw(ByteArray(20)).u64(7).bytes(sealedCode).string(plainCode).string("+36201234567").string("36").string("201234567")
    }

    private fun link(approve: () -> Frame): LinkedAccount = runBlocking {
        waiting.start { frame -> received += frame.type; if (frame.type == 6) approve() else null }
        linked.start { frame ->
            received += frame.type
            when (frame.type) {
                6 -> frame(PreKeyStockRequest.TYPE) { u64(9).u32(3) }
                301 -> frame(291) { raw(ByteArray(20)).u64(8).bytes(seal(identity.private, "Ah9L2x74")) }
                else -> null
            }
        }
        linking.link(onCode = { code = it }, onScanned = {})
    }

    @Test
    fun `links with a code that comes in the clear`() {
        val account = link { approval(ByteArray(0), "123456") }

        assertTrue(Regex("viber://auth\\?u=[0-9a-f]{40}&k=[A-Za-z0-9_-]{43}\\.&r=1&v=2").matches(code), code)
        assertEquals(code.substringAfter("u=").substringBefore("&"), account.credentials.udid.toHex())
        assertContentEquals(deviceKey, account.credentials.deviceKey)
        assertEquals("member", account.credentials.memberId)
        assertContentEquals(identity.private, account.keys.identity.private)
        assertEquals(3, account.preKeys.size)
        assertEquals("+36201234567", account.phone)
        assertEquals(2, account.logins)

        assertEquals(listOf("SecondaryPreRegister", "RegisterUser", "ActivateUser"), requests.map { it.first })
        assertTrue("<DeviceType>Nova Phone  Co Linux (x86_64)</DeviceType>" in requests[0].second)
        assertTrue("<SecondaryDevice>1</SecondaryDevice>" in requests[1].second)
        assertTrue("<PhoneNumber>201234567</PhoneNumber>" in requests[1].second)
        assertTrue("<ActivationCode>123456</ActivationCode>" in requests[2].second)
    }

    @Test
    fun `links with an encrypted code`() {
        link { approval(seal("654321".toByteArray(), "hTWZKT3E"), "") }
        assertTrue("<ActivationCode>654321</ActivationCode>" in requests[2].second)
    }

    @Test
    fun `tells when the phone could not link it`() {
        assertFailsWith<RegistrationRefused> { link { Frame(722, buildBytes { u64(7).u32(2) }) } }
        assertEquals(listOf("SecondaryPreRegister"), requests.map { it.first })
    }
}
