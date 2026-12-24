package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.IOException
import java.io.StringReader
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

/** A phone number, split the way the registration needs it. [country] is the two-letter code. */
data class PhoneNumber(val callingCode: String, val national: String, val country: String) {
    val international: String get() = "+$callingCode$national"
}

/** What the account's owner sees in the list of their devices. */
class PhoneModel(val manufacturer: String, val model: String, val osVersion: String, val language: String)

/**
 * What the phone knows about its SIM card and mobile network, which the server weighs before it sends a code.
 * [operator] and [simOperator] are the MCC and MNC run together, as Android reports them.
 */
class PhoneNetwork(
    val countryIso: String = "",
    val operator: String = "",
    val simOperator: String = "",
    val hasSim: Boolean = false,
    val isVpnActive: Boolean = false,
    val carrierCheck: CarrierCheck = CarrierCheck.MOBILE_DATA_OFF,
) {
    /** Whether the number can be checked through the carrier, over mobile data, without any code. */
    enum class CarrierCheck(internal val wire: String) {
        POSSIBLE("eligible"),
        MOBILE_DATA_OFF("mobile_data_off"),
        NO_SIM("no_sim"),
        AIRPLANE_MODE("airplane_mode"),
    }
}

/** How the code that proves the ownership of a number reaches its owner. */
enum class CodeChannel(val codeLength: Int, internal val activationType: String) {
    SMS(6, "0"),

    /** The code is the end of the number that calls. */
    MISSED_CALL(4, "7"),

    /** The code is shown by Viber on another device that uses this number. */
    OTHER_DEVICE(6, "8"),

    /** The carrier has confirmed the number; only a PIN may still be needed. */
    CARRIER(0, "12"),
}

/** [function] is the request that was refused, [serverMessage] the server's own words, if it gave any. */
class RegistrationRefused(val reason: Reason, val status: String, val function: String = "", val serverMessage: String = "") :
    IOException("$function refused: $reason (status $status)${if (serverMessage.isEmpty()) "" else ": $serverMessage"}") {
    enum class Reason { BLOCKED, WRONG_NUMBER, WRONG_CODE, WRONG_PIN, EXPIRED, TOO_MANY_ATTEMPTS, OTHER }
}

/**
 * Registers this device as the main device of a phone number: [begin], then [confirm] with the code that arrives.
 * Viber on the phone that used the number before is signed out.
 *
 * [http] must not follow redirects itself, because it would turn the request into an empty GET.
 * [mobileData] opens a client that goes over mobile data, for the carrier's check of the number.
 */
class Registration(
    private val http: OkHttpClient,
    val phone: PhoneNumber,
    private val device: PhoneModel,
    private val network: PhoneNetwork = PhoneNetwork(),
    private val mobileData: (suspend () -> OkHttpClient)? = null,
) {
    private var udid = randomBytes(UDID_SIZE)
    private val preRegisterId = Base64.getEncoder().encodeToString(SecureRandom().nextLong().toString().toByteArray())
    private val language = device.language.viberLanguage()
    private val manufacturer = device.manufacturer.lowercase(Locale.US).ifBlank { "android" }
    private var callFlow = 0
    private var hasCalled = false
    private var messagesSent = 0
    private var carrierCode: String? = null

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
            "141", "142" -> {
                carrierCode = checkWithCarrier(reply)
                channel = CodeChannel.CARRIER
                if (!needsPin) return confirm("")
            }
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
            "ViberVersion" to VERSION, "MCCSim" to network.simOperator.mcc(), "MNCSim" to network.simOperator.mnc(),
            "MCCNetwork" to network.operator.mcc(), "MNCNetwork" to network.operator.mnc(), "AttemptNumber" to "$messagesSent",
        )
        if (reply.status != OK) throw reply.refusal()
        channel = CodeChannel.SMS
        route = null
    }

    /** [code] is ignored when the carrier has confirmed the number. */
    suspend fun confirm(code: String, pin: String = ""): DeviceCredentials {
        val activationCode = if (channel == CodeChannel.CARRIER) checkNotNull(carrierCode) else code
        val fields = listOfNotNull(
            "UDID" to udid.toHex(), "ActivationCode" to activationCode, ("PINCode" to pin).takeIf { pin.isNotEmpty() },
            "ProtocolVersion" to "8", "Language" to language, "System" to "Android", "PreRegisterId" to preRegisterId,
            "ActivationType" to channel.activationType, route?.let { "Route" to it }, "DeviceProperties" to "",
        )
        val reply = post("ActivateUser", *fields.toTypedArray())
        if (reply.status == "124") needsPin = true
        if (reply.status != OK) throw reply.refusal()
        return reply.credentials() ?: throw IOException("the server accepted the code but sent no credentials")
    }

    /** The fields and their order are those of the official app. */
    private suspend fun register() = post(
        "RegisterUser",
        "EUDID" to nested("Signature" to "", "Timestamp" to "10"),
        "PreRegisterId" to preRegisterId, "PhoneInputMethod" to "1", "PreRegCode" to "", "BuildType" to "1",
        "ConsentsData" to CONSENTS, "ContinueAfterSmsExceed" to "0", "DeviceProperties" to "",
        "OutboundSms" to "0", // texts sent by this phone need push messages, which Nova does not get
        "SnaEligibility" to (if (mobileData == null) PhoneNetwork.CarrierCheck.MOBILE_DATA_OFF else network.carrierCheck).wire,
        "SimCount" to if (network.hasSim) "1" else "0", "VpnActive" to if (network.isVpnActive) "1" else "0",
        "PhoneNumber" to phone.national, "PushToken" to "", "CountryIDDCode" to phone.callingCode, "UDID" to udid.toHex(),
        "DeviceType" to device.model, "Device" to "phone", "DeviceManuf" to manufacturer,
        "SystemVersion" to device.osVersion, "System" to "Android", "Language" to language, "ViberVersion" to VERSION,
        "CC" to network.countryIso.lowercase(Locale.US), "MCC" to network.operator.mcc(), "MNC" to network.operator.mnc(),
        "VoIP" to "1", "MCCSim" to network.simOperator.mcc(), "MNCSim" to network.simOperator.mnc(),
        "MCCNetwork" to network.operator.mcc(), "MNCNetwork" to network.operator.mnc(),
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

    /**
     * The carrier sees the number of the SIM card that mobile data goes through, and answers the login page it opens
     * with a redirect that carries a code. Viber trades that code for the activation code.
     */
    private suspend fun checkWithCarrier(reply: Reply): String {
        val params = reply.child("SnaParams") ?: throw IOException("the server wants a carrier check but sent no details")
        val cellular = mobileData?.invoke() ?: throw reply.refusal()
        fun param(name: String) = params.text(name).orEmpty()
        val number = phone.callingCode + phone.national

        param("CoverageEndpoint").takeIf { it.isNotEmpty() }?.let { coverage ->
            val address = coverage.toHttpUrl().newBuilder().addQueryParameter("client_id", param("ClientId"))
                .addQueryParameter("phone", number).build()
            val following = cellular.newBuilder().followRedirects(true).followSslRedirects(true).build()
            val covered = following.get(address.toString()).use { it.isSuccessful && it.body!!.string().contains("true", ignoreCase = true) }
            if (!covered) throw IOException("the carrier cannot check this number")
        }

        var address = param("AuthEndpoint").toHttpUrl().newBuilder()
            .addQueryParameter("request", param("Request")).addQueryParameter("client_id", param("ClientId"))
            .addQueryParameter("response_type", param("ResponseType")).addQueryParameter("scope", param("Scope"))
            .build()
        var state = param("State")
        repeat(MAX_REDIRECTS) {
            val location = cellular.get(address.toString()).use { response ->
                if (!response.isRedirect) throw IOException("the carrier answered HTTP ${response.code} instead of a redirect")
                response.header("Location") ?: throw IOException("the carrier's redirect has no address")
            }
            val next = address.resolve(location) ?: throw IOException("the carrier redirected to $location")
            val code = next.queryParameter("code")
            if (code != null) {
                next.queryParameter("state")?.let { state = it }
                return activationCodeFor(code, state)
            }
            address = next
        }
        throw IOException("the carrier redirected too many times")
    }

    private suspend fun activationCodeFor(authorizationCode: String, state: String): String {
        val json = buildJsonObject {
            put("state", state)
            put("authorizationCode", authorizationCode)
        }.toString()
        val address = "https://registration-api.viber.com/v1/device/${udid.toHex()}/sna/verify"
        val answer = send(address, json.toRequestBody(JSON)) { response ->
            if (!response.isSuccessful) throw IOException("the carrier check failed: HTTP ${response.code} ${response.excerpt()}")
            Json.parseToJsonElement(response.body!!.string()) as? JsonObject
        }
        return (answer?.get("activationCode") as? JsonPrimitive)?.content
            ?: throw IOException("the carrier check gave no activation code")
    }

    private suspend fun OkHttpClient.get(address: String): Response {
        val request = Request.Builder().url(address).header("User-Agent", "Android").build()
        return runInterruptible(Dispatchers.IO) { newCall(request).execute() }
    }

    private suspend fun post(function: String, vararg fields: Pair<String, String>): Reply {
        val xml = buildString {
            append("<${function}Request>\n")
            for ((tag, value) in fields) {
                append(INDENT).append(element(tag, if (value.startsWith('\n')) value + INDENT else value.escaped())).append('\n')
            }
            append("</${function}Request>")
        }
        // Spaces as %20 and no charset in the type, as the official app's HTTP library writes it.
        val body = ("XMLDOC=" + URLEncoder.encode(xml, "UTF-8").replace("+", "%20")).toByteArray().toRequestBody(FORM)
        return send("$ADDRESS?function=$function", body) { response ->
            if (!response.isSuccessful) throw IOException("$function: HTTP ${response.code} ${response.excerpt()}")
            Reply.parse(response.body!!.string(), function)
        }
    }

    /** Follows redirects by hand, sending the same request on, but only to Viber over HTTPS. */
    private suspend fun <T> send(address: String, body: RequestBody, read: (Response) -> T): T {
        var url = address.toHttpUrl()
        repeat(MAX_REDIRECTS) {
            val request = Request.Builder().url(url)
                .header("User-Agent", "Android")
                .header("x-client-type", "android")
                .header("x-client-os", "Android_${device.osVersion}")
                .header("x-client-version", VERSION)
                .header("x-client-device", manufacturer)
                .header("x-request-id", UUID.randomUUID().toString())
                .header("x-client-language", language)
                .header("x-client-phone-cc", phone.callingCode)
                .post(body)
                .build()
            var answer: Result<T>? = null
            val location = runInterruptible(Dispatchers.IO) {
                http.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        response.header("Location") ?: throw IOException("redirect without an address")
                    } else {
                        answer = Result.success(read(response))
                        null
                    }
                }
            }
            answer?.let { return it.getOrThrow() }
            url = url.resolve(checkNotNull(location)) ?: throw IOException("redirect to $location")
            if (!url.isHttps || !(url.host == "viber.com" || url.host.endsWith(".viber.com"))) {
                throw IOException("the registration server redirected away from Viber: ${url.host}")
            }
        }
        throw IOException("the registration server redirected too many times")
    }

    private class Reply(private val root: Element, private val function: String) {
        val status = text("Status").orEmpty()

        fun text(name: String): String? = root.text(name)

        fun child(name: String): Element? = root.child(name)

        fun refusal() = RegistrationRefused(
            REASONS[status] ?: RegistrationRefused.Reason.OTHER, status, function, text("ErrorMessage") ?: text("Message").orEmpty(),
        )

        companion object {
            fun parse(xml: String, function: String): Reply {
                val root = try {
                    val factory = DocumentBuilderFactory.newInstance().apply {
                        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                        isExpandEntityReferences = false
                    }
                    factory.newDocumentBuilder().parse(InputSource(StringReader(xml.removePrefix("\uFEFF").trim()))).documentElement
                } catch (failure: SAXException) {
                    throw IOException("$function: the server sent something unreadable", failure)
                }
                if (root.tagName != "${function}Response") throw IOException("$function: the server answered with <${root.tagName}>")
                return Reply(root, function)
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
        const val VERSION = DeviceProfile.APP_VERSION
        const val UDID_SIZE = 20
        const val OK = "1"
        const val MAX_REDIRECTS = 10

        /** The official app writes its requests three spaces deep, one field to a line. */
        const val INDENT = "   "
        val FORM = "application/x-www-form-urlencoded".toMediaType()
        val JSON = "application/json".toMediaType()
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

        /** Child elements one level deeper; a value that starts with a line break is written as it is. */
        fun nested(vararg children: Pair<String, String>) =
            children.joinToString("") { (name, value) -> "\n$INDENT$INDENT" + element(name, value.escaped()) } + "\n"

        fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

        fun String.mcc() = if (length >= 3) take(3) else ""
        fun String.mnc() = if (length > 3) drop(3) else ""

        fun Element.child(name: String): Element? {
            val nodes = childNodes
            return (0 until nodes.length).map(nodes::item).firstOrNull { it is Element && it.tagName == name } as Element?
        }

        fun Element.text(name: String): String? = child(name)?.textContent?.trim()?.ifEmpty { null }

        fun Response.excerpt() = body?.string().orEmpty().take(200).replace('\n', ' ')

        /** Viber wants today's codes for the few languages that Java still calls by their old ones. */
        fun String.viberLanguage() = when (val code = lowercase(Locale.US).substringBefore('-').substringBefore('_')) {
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
