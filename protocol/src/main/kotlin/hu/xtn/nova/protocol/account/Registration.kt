package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.DeviceCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.IOException
import java.io.StringReader
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

/** A phone number, split the way the registration needs it. [country] is the two-letter code. */
data class PhoneNumber(val callingCode: String, val national: String, val country: String) {
    val international: String get() = "+$callingCode$national"
}

/** What the account's owner sees in the list of their devices. */
class PhoneModel(val manufacturer: String, val model: String, val osVersion: String, val language: String)

/** How the code that proves the ownership of a number reaches its owner. */
enum class CodeChannel(val codeLength: Int, internal val activationType: String) {
    SMS(6, "0"),

    /** The code is the end of the number that calls. */
    MISSED_CALL(4, "7"),

    /** The code is shown by Viber on another device that uses this number. */
    OTHER_DEVICE(6, "8"),
}

class RegistrationRefused(val reason: Reason, val status: String) : IOException("registration refused: $reason (status $status)") {
    enum class Reason { BLOCKED, WRONG_NUMBER, WRONG_CODE, WRONG_PIN, EXPIRED, TOO_MANY_ATTEMPTS, OTHER }
}

/**
 * Registers this device as the main device of a phone number: [begin], then [confirm] with the code that arrives.
 * Viber on the phone that used the number before is signed out.
 */
class Registration(private val http: OkHttpClient, val phone: PhoneNumber, private val device: PhoneModel) {
    private var udid = randomBytes(UDID_SIZE)
    private val preRegisterId = Base64.getEncoder().encodeToString(SecureRandom().nextLong().toString().toByteArray())
    private val language = device.language.viberLanguage()
    private var callFlow = 0
    private var hasCalled = false
    private var messagesSent = 0

    /** Set when the code comes by a call that the server allowed only because too many texts were sent. */
    private var route: String? = null

    /** Where to expect the code. */
    var channel = CodeChannel.SMS
        private set

    /** Whether the account is protected by a PIN, which [confirm] needs as well. */
    var needsPin = false
        private set

    /** Asks for a code. Returns the credentials at once if the server does not want one. */
    suspend fun begin(): DeviceCredentials? {
        var reply = register()
        if (reply.status in UDID_TAKEN) {
            udid = randomBytes(UDID_SIZE)
            reply = register()
        }
        needsPin = reply.status in PIN_NEEDED
        if (reply.text("SkipActivation") == "1") {
            return reply.credentials() ?: throw IOException("the server skipped the code but sent no credentials")
        }
        when (reply.status) {
            OK, "2" -> channel = CodeChannel.SMS
            "136" -> channel = CodeChannel.OTHER_DEVICE
            "128", "138" -> call()
            "131", "137" -> call(flow = 1)
            "132" -> callAfterTexts()
            else -> throw reply.refusal()
        }
        return null
    }

    /** Asks for another code, now through [through]. */
    suspend fun sendAgain(through: CodeChannel) {
        if (through == CodeChannel.MISSED_CALL) return if (hasCalled) call(callFlow) else callAfterTexts()
        messagesSent++
        val reply = post(
            "ResendSMS",
            "UDID" to udid.toHex(), "Device" to "phone", "System" to "Android", "Language" to language,
            "ViberVersion" to VERSION, "MCCSim" to "", "MNCSim" to "", "MCCNetwork" to "", "MNCNetwork" to "",
            "AttemptNumber" to "$messagesSent",
        )
        if (reply.status != OK) throw reply.refusal()
        channel = CodeChannel.SMS
        route = null
    }

    suspend fun confirm(code: String, pin: String = ""): DeviceCredentials {
        val fields = listOfNotNull(
            "UDID" to udid.toHex(), "ActivationCode" to code, ("PINCode" to pin).takeIf { pin.isNotEmpty() },
            "ProtocolVersion" to "8", "Language" to language, "System" to "Android", "PreRegisterId" to preRegisterId,
            "ActivationType" to channel.activationType, route?.let { "Route" to it }, "DeviceProperties" to "",
        )
        val reply = post("ActivateUser", *fields.toTypedArray())
        if (reply.status != OK) throw reply.refusal()
        return reply.credentials() ?: throw IOException("the server accepted the code but sent no credentials")
    }

    /** The fields and their order are those of the official app; it leaves out what it does not know. */
    private suspend fun register() = post(
        "RegisterUser",
        "EUDID" to element("Signature", "") + element("Timestamp", "10"),
        "PreRegisterId" to preRegisterId, "PhoneInputMethod" to "1", "PreRegCode" to "", "BuildType" to "1",
        "ConsentsData" to CONSENTS, "ContinueAfterSmsExceed" to "0", "DeviceProperties" to "",
        "OutboundSms" to "0", // texts sent by this phone need push messages, which Nova does not get
        "SnaEligibility" to "mobile_data_off", // keeps the server from checking the number through the carrier
        "SimCount" to "1", "VpnActive" to "0",
        "PhoneNumber" to phone.national, "PushToken" to "", "CountryIDDCode" to phone.callingCode, "UDID" to udid.toHex(),
        "DeviceType" to device.model, "Device" to "phone", "DeviceManuf" to device.manufacturer.lowercase(),
        "SystemVersion" to device.osVersion, "System" to "Android", "Language" to language, "ViberVersion" to VERSION,
        "CC" to "", "MCC" to "", "MNC" to "", "VoIP" to "1", "MCCSim" to "", "MNCSim" to "", "MCCNetwork" to "",
        "MNCNetwork" to "",
        "NoHangup" to "1", // the code call is not answered and hung up by Nova, the user reads it off the screen
        "ReRegisterState" to "0",
    )

    private suspend fun call(flow: Int = 0) {
        val function = if (hasCalled) "ReFlashCall" else "FlashCall"
        val reply = post(
            function,
            "UDID" to udid.toHex(), "Device" to "phone", "System" to "Android", "Flow" to "$flow",
            "ViberVersion" to VERSION, "PhoneNumber" to phone.national, "PushToken" to "",
        )
        if (reply.status != OK) throw reply.refusal()
        callFlow = flow
        hasCalled = true
        channel = CodeChannel.MISSED_CALL
    }

    private suspend fun callAfterTexts() {
        call(flow = 2)
        route = "3"
    }

    private suspend fun post(function: String, vararg fields: Pair<String, String>): Reply {
        val content = fields.joinToString("") { (tag, value) -> element(tag, if (tag == "EUDID") value else value.escaped()) }
        val xml = element("${function}Request", content)
        // Spaces as %20 and no charset in the type, as the official app's HTTP library writes it.
        val body = ("XMLDOC=" + URLEncoder.encode(xml, "UTF-8").replace("+", "%20")).toByteArray()
        val request = Request.Builder().url("$ADDRESS?function=$function")
            .header("User-Agent", "Android")
            .header("x-client-type", "android")
            .header("x-client-os", "Android_${device.osVersion}")
            .header("x-client-version", VERSION)
            .header("x-client-device", device.manufacturer.lowercase().ifBlank { "android" })
            .header("x-request-id", UUID.randomUUID().toString())
            .header("x-client-language", language)
            .header("x-client-phone-cc", phone.callingCode)
            .post(body.toRequestBody(FORM))
            .build()
        return runInterruptible(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("registration server: HTTP ${response.code}")
                Reply.parse(response.body!!.string())
            }
        }
    }

    private class Reply(private val root: Element) {
        val status = text("Status").orEmpty()

        fun text(name: String): String? = root.getElementsByTagName(name).item(0)?.textContent?.trim()?.ifEmpty { null }

        fun refusal() = RegistrationRefused(REASONS[status] ?: RegistrationRefused.Reason.OTHER, status)

        companion object {
            fun parse(xml: String): Reply = try {
                val source = InputSource(StringReader(xml.trim().removePrefix("\uFEFF")))
                Reply(DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(source).documentElement)
            } catch (failure: SAXException) {
                throw IOException("the registration server sent something unreadable", failure)
            }
        }
    }

    private fun Reply.credentials(): DeviceCredentials? {
        val deviceKey = text("DeviceKey") ?: return null
        val memberId = text("MID") ?: text("mid") ?: return null
        return DeviceCredentials(udid, deviceKey.hexToBytes(), memberId)
    }

    private companion object {
        const val ADDRESS = "https://secure.viber.com/viber/viber.php"

        /** The official release whose registration requests these are. */
        const val VERSION = "28.1.1.0"
        const val UDID_SIZE = 20
        const val OK = "1"
        val FORM = "application/x-www-form-urlencoded".toMediaType()
        val UDID_TAKEN = setOf("102", "109", "119")
        val PIN_NEEDED = setOf("2", "137", "138", "140", "142")
        val REASONS = mapOf(
            "0" to RegistrationRefused.Reason.BLOCKED,
            "104" to RegistrationRefused.Reason.WRONG_NUMBER,
            "121" to RegistrationRefused.Reason.WRONG_NUMBER,
            "122" to RegistrationRefused.Reason.WRONG_NUMBER,
            "107" to RegistrationRefused.Reason.EXPIRED,
            "108" to RegistrationRefused.Reason.WRONG_CODE,
            "124" to RegistrationRefused.Reason.WRONG_PIN,
        ) + listOf("113", "123", "129", "130", "133", "134", "135")
            .associateWith { RegistrationRefused.Reason.TOO_MANY_ATTEMPTS }

        /** What the official app sends for a user who has not answered its consent questions. */
        const val CONSENTS = """{"consents":[{"type":1,"status_code":2,"extra_data":{"consent_extra_data":[{}]}},""" +
            """{"type":2,"status_code":2,"extra_data":{"consent_extra_data":[{}]}},""" +
            """{"type":3,"status_code":1,"extra_data":{"consent_extra_data":[{"flag":"Activate_System_Message_sendCodeSMS_Timer"}]}}]}"""

        fun element(name: String, content: String) = "<$name>$content</$name>"
        fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        /** Viber wants today's codes for the few languages that Java still calls by their old ones. */
        fun String.viberLanguage() = when (val code = lowercase().substringBefore('-').substringBefore('_')) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "ckb" -> "ku"
            "" -> "en"
            else -> code
        }
    }
}

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    if (length % 2 != 0 || any { it.digitToIntOrNull(16) == null }) throw IOException("not a hexadecimal number")
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
