package hu.xtn.nova.protocol.account

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RegistrationTest {
    private val requests = mutableListOf<Pair<String, String>>()
    private val answers = ArrayDeque<String>()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request.url.queryParameter("function")!! to (request.body as FormBody).value(0)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("")
            .body(answers.removeFirst().toResponseBody()).build()
    }.build()

    private val registration =
        Registration(http, PhoneNumber("36", "201234567", "HU"), PhoneModel("A & B", "Phone", "15", "hu"))

    private fun answer(status: String, more: String = "") = answers.addLast("<?xml version=\"1.0\"?><R><Status>$status</Status>$more</R>")

    private fun udidOf(request: Int) = requests[request].second.substringAfter("<UDID>").substringBefore("</UDID>")

    @Test
    fun `signs in with a code from a text message`() = runTest {
        answer("1")
        assertNull(registration.begin())
        assertEquals(CodeChannel.SMS, registration.channel)
        assertEquals("+36201234567", registration.phone.international)
        assertTrue("<PhoneNumber>201234567</PhoneNumber>" in requests[0].second)
        assertTrue("<DeviceManuf>A &amp; B</DeviceManuf>" in requests[0].second)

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
