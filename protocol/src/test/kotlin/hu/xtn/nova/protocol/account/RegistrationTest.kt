package hu.xtn.nova.protocol.account

import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RegistrationTest {
    private val requests = mutableListOf<Pair<String, String>>()
    private val answers = ArrayDeque<String>()
    private val headers = mutableListOf<Headers>()
    private val types = mutableListOf<String>()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        headers += request.headers
        types += request.body!!.contentType().toString()
        val function = request.url.queryParameter("function")!!
        requests += function to URLDecoder.decode(body.removePrefix("XMLDOC="), "UTF-8")
        val answer = answers.removeFirst().replace("<R>", "<${function}Response>").replace("</R>", "</${function}Response>")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("")
            .body(answer.toResponseBody()).build()
    }.build()

    private val registration =
        Registration(
            http, PhoneNumber("36", "201234567", "HU"), PhoneModel("A & B", "Phone", "15", "hu"),
            PhoneNetwork(countryIso = "hu", operator = "21630", simOperator = "21630", hasSim = true),
        )

    private fun answer(status: String, more: String = "") = answers.addLast("<?xml version=\"1.0\"?><R><Status>$status</Status>$more</R>")

    private fun udidOf(request: Int) = requests[request].second.substringAfter("<UDID>").substringBefore("</UDID>")

    @Test
    fun `signs in with a code from a text message`() = runTest {
        answer("1")
        assertNull(registration.begin())
        assertEquals(CodeChannel.SMS, registration.channel)
        assertEquals("+36201234567", registration.phone.international)
        assertTrue("<PhoneNumber>201234567</PhoneNumber>" in requests[0].second)
        assertTrue("<DeviceManuf>a &amp; b</DeviceManuf>" in requests[0].second)
        assertFalse("SixDigitsCode" in requests[0].second)
        assertEquals("android", headers[0]["x-client-type"])
        assertEquals("Android_15", headers[0]["x-client-os"])
        assertEquals("36", headers[0]["x-client-phone-cc"])
        assertEquals("application/x-www-form-urlencoded", types[0])

        answer("1", "<DeviceKey>${"ab".repeat(32)}</DeviceKey><MID>member</MID>")
        val credentials = registration.confirm("123456")
        assertEquals("member", credentials.memberId)
        assertEquals(udidOf(0), credentials.udid.toHex())
        assertEquals("ActivateUser", requests[1].first)
    }

    @Test
    fun `follows the server to a missed call`() = runTest {
        answer("138")
        answer("1")
        assertNull(registration.begin())
        assertEquals(CodeChannel.MISSED_CALL, registration.channel)
        assertTrue(registration.needsPin)
        answer("1")
        registration.sendAgain(CodeChannel.MISSED_CALL)
        assertEquals(listOf("RegisterUser", "FlashCall", "ReFlashCall"), requests.map { it.first })
    }

    @Test
    fun `takes the code from another device`() = runTest {
        answer("136")
        assertNull(registration.begin())
        assertEquals(CodeChannel.OTHER_DEVICE, registration.channel)
        answer("1", "<DeviceKey>${"ab".repeat(32)}</DeviceKey><MID>member</MID>")
        registration.confirm("123456")
        assertTrue("<ActivationType>8</ActivationType>" in requests[1].second)
    }

    @Test
    fun `calls after too many texts`() = runTest {
        answer("132")
        answer("1")
        assertNull(registration.begin())
        assertEquals(CodeChannel.MISSED_CALL, registration.channel)
        assertTrue("<Flow>2</Flow>" in requests[1].second)
        answer("1", "<DeviceKey>${"ab".repeat(32)}</DeviceKey><MID>member</MID>")
        registration.confirm("1234")
        assertTrue("<Route>3</Route>" in requests[2].second)
    }

    @Test
    fun `writes the request as the official app does`() = runTest {
        answer("1")
        registration.begin()
        val xml = requests[0].second
        assertTrue(xml.startsWith("<RegisterUserRequest>\n   <EUDID>\n      <Signature></Signature>\n      <Timestamp>10</Timestamp>\n   </EUDID>\n"))
        assertTrue("&quot;consents&quot;" in xml)
        assertTrue("<SimCount>1</SimCount>" in xml)
        assertTrue("<MCCSim>216</MCCSim>\n   <MNCSim>30</MNCSim>" in xml)
        assertTrue("<CC>hu</CC>" in xml)
    }

    @Test
    fun `refuses with the server's words`() {
        answer("0", "<ErrorMessage>not now</ErrorMessage>")
        val failure = assertThrows<RegistrationRefused> { runBlocking { registration.begin() } }
        assertEquals("RegisterUser", failure.function)
        assertEquals("not now", failure.serverMessage)
    }

    @Test
    fun `tries another device id once`() = runTest {
        answer("109")
        answer("1")
        registration.begin()
        assertNotEquals(udidOf(0), udidOf(1))
    }

    @Test
    fun `tells why it was refused`() {
        answer("1")
        answer("108")
        val failure = assertThrows<RegistrationRefused> { runBlocking { registration.begin(); registration.confirm("000000") } }
        assertEquals(RegistrationRefused.Reason.WRONG_CODE, failure.reason)
    }
}
