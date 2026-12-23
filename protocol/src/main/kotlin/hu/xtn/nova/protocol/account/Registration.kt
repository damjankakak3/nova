package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.IOException
import java.io.StringReader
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

class RegistrationRefused(val reason: Reason, status: String) : IOException("registration refused: $reason (status $status)") {
    enum class Reason { BLOCKED, WRONG_NUMBER, WRONG_CODE, WRONG_PIN, EXPIRED, TOO_MANY_ATTEMPTS, OTHER }
}

/**
 * Registers this device as the main device of a phone number: [begin], then [confirm] with the code that arrives.
 * Viber on the phone that used the number before is signed out.
 */
class Registration(private val http: OkHttpClient, val phone: PhoneNumber, private val device: PhoneModel) {
    private var udid = randomBytes(UDID_SIZE)
    private var callFlow = 0
    private var hasCalled = false
    private var messagesSent = 0

    /** Where to expect the code. */
    var channel = CodeChannel.SMS
        private set

    /** Whether the account is protected by a PIN, which [confirm] needs as well. */
    var needsPin = false
        private set

    /** Asks for a code. Returns the credentials at once if the server does not want one. */
    suspend fun begin(byCall: Boolean = false): DeviceCredentials? {
        var reply = register(byCall)
        if (reply.status in UDID_TAKEN) {
            udid = randomBytes(UDID_SIZE)
            reply = register(byCall)
        }
        needsPin = reply.status in PIN_NEEDED
        when (reply.status) {
            OK, "2" -> {
                channel = CodeChannel.SMS
                if (reply.text("SkipActivation") == "1") reply.credentials()?.let { return it }
                if (byCall) call()
            }
            "128", "138" -> call()
            "131", "137" -> {
                callFlow = 1
                call()
            }
            "139", "140" -> channel = CodeChannel.OTHER_DEVICE
            else -> throw reply.refusal()
        }
        return null
    }

    /** Asks for another code, now through [through]. */
    suspend fun sendAgain(through: CodeChannel) {
        if (through == CodeChannel.MISSED_CALL) return call()
        messagesSent++
        val reply = post(
            "ResendSMS",
            "UDID" to udid.toHex(), "Device" to "phone", "System" to "Android", "Language" to device.language,
            "ViberVersion" to DeviceProfile.APP_VERSION, "MCCSim" to "", "MNCSim" to "", "MCCNetwork" to "",
            "MNCNetwork" to "", "AttemptNumber" to "$messagesSent",
        )
        if (reply.status != OK) throw reply.refusal()
        channel = CodeChannel.SMS
    }

    suspend fun confirm(code: String, pin: String = ""): DeviceCredentials {
        val fields = listOfNotNull(
            "UDID" to udid.toHex(), "ActivationCode" to code, ("PINCode" to pin).takeIf { pin.isNotEmpty() },
            "ProtocolVersion" to "8", "Language" to device.language, "System" to "Android",
            "ActivationType" to channel.activationType,
        )
        val reply = post("ActivateUser", *fields.toTypedArray())
        if (reply.status != OK) throw reply.refusal()
        return reply.credentials() ?: throw IOException("the server accepted the code but sent no credentials")
    }

    private suspend fun register(byCall: Boolean) = post(
        "RegisterUser",
        "PhoneNumber" to phone.national, "PushToken" to "", "CountryIDDCode" to phone.callingCode, "UDID" to udid.toHex(),
        "DeviceType" to device.model, "Device" to "phone", "DeviceManuf" to device.manufacturer,
        "SystemVersion" to device.osVersion, "System" to "Android", "Language" to device.language,
        "ViberVersion" to DeviceProfile.APP_VERSION, "CC" to phone.country.lowercase(), "MCC" to "", "MNC" to "",
        "VoIP" to "1", "MCCSim" to "", "MNCSim" to "", "MCCNetwork" to "", "MNCNetwork" to "",
        "SixDigitsCode" to "1", "SecureMessaging" to "1", "NoHangup" to if (byCall) "0" else "1",
        "ReRegisterState" to "0", DEVICE_SIGNATURE, "PhoneInputMethod" to "0", "BuildType" to "1", "ContinueAfterSmsExceed" to "0",
        "OutboundSms" to "0", "VpnActive" to "0",
    )

    private suspend fun call() {
        val function = if (hasCalled) "ReFlashCall" else "FlashCall"
        val reply = post(
            function,
            "UDID" to udid.toHex(), "Device" to "phone", "System" to "Android", "Flow" to "$callFlow",
            "ViberVersion" to DeviceProfile.APP_VERSION, "PhoneNumber" to phone.national, "PushToken" to "",
        )
        if (reply.status != OK) throw reply.refusal()
        hasCalled = true
        channel = CodeChannel.MISSED_CALL
    }

    private suspend fun post(function: String, vararg fields: Pair<String, String>): Reply {
        val content = fields.joinToString("") { (tag, value) -> element(tag, if (tag == "EUDID") value else value.escaped()) }
        val request = Request.Builder().url("$ADDRESS?function=$function").header("User-Agent", "Android")
            .post(FormBody.Builder().add("XMLDOC", element("${function}Request", content)).build()).build()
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
                Reply(DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(xml.trim()))).documentElement)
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
        const val UDID_SIZE = 20
        const val OK = "1"
        val UDID_TAKEN = setOf("109", "119")
        val PIN_NEEDED = setOf("2", "137", "138", "140", "142")
        val REASONS = mapOf(
            "0" to RegistrationRefused.Reason.BLOCKED,
            "104" to RegistrationRefused.Reason.WRONG_NUMBER,
            "121" to RegistrationRefused.Reason.WRONG_NUMBER,
            "122" to RegistrationRefused.Reason.WRONG_NUMBER,
            "107" to RegistrationRefused.Reason.EXPIRED,
            "108" to RegistrationRefused.Reason.WRONG_CODE,
            "124" to RegistrationRefused.Reason.WRONG_PIN,
        ) + listOf("113", "123", "129", "130", "132", "133", "134", "135")
            .associateWith { RegistrationRefused.Reason.TOO_MANY_ATTEMPTS }

        /** Meant for a proof of the device's identity, which the server does not insist on. */
        val DEVICE_SIGNATURE = "EUDID" to element("Signature", "") + element("Timestamp", "10")

        fun element(name: String, content: String) = "<$name>$content</$name>"
        fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    if (length % 2 != 0 || any { it.digitToIntOrNull(16) == null }) throw IOException("not a hexadecimal number")
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
