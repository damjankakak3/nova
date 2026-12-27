package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.transport.DeviceCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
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
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The servers that let devices into an account. [http] must not follow redirects itself, because it would turn the
 * request into an empty GET. [introduce] adds the headers by which the official app tells what it is.
 */
internal class ActivationServer(private val http: OkHttpClient, private val introduce: Request.Builder.() -> Unit) {
    /** Calls [function] with a document that has been encoded the way the official app does it. */
    suspend fun post(address: String, function: String, document: String): ActivationReply =
        send("$address?function=$function", "XMLDOC=$document".toByteArray().toRequestBody(FORM)) { response ->
            if (!response.isSuccessful) throw IOException("$function: HTTP ${response.code} ${response.excerpt()}")
            ActivationReply.parse(response.body!!.string(), function)
        }

    /** Follows redirects by hand, sending the same request on, but only to Viber over HTTPS. */
    suspend fun <T> send(address: String, body: RequestBody, read: (Response) -> T): T {
        var url = address.toHttpUrl()
        repeat(MAX_REDIRECTS) {
            val request = Request.Builder().url(url).apply(introduce).post(body).build()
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

    private companion object {
        const val MAX_REDIRECTS = 10
        val FORM = "application/x-www-form-urlencoded".toMediaType()
    }
}

internal class ActivationReply private constructor(private val root: Element, private val function: String) {
    val status = text("Status").orEmpty()

    fun text(name: String): String? = root.text(name)

    fun child(name: String): Element? = root.child(name)

    fun refusal() = RegistrationRefused(
        REASONS[status] ?: RegistrationRefused.Reason.OTHER, status, function, text("ErrorMessage") ?: text("Message").orEmpty(),
    )

    /** The credentials of the device with this [udid], if the server has sent them. */
    fun credentials(udid: ByteArray): DeviceCredentials? {
        val deviceKey = text("DeviceKey") ?: return null
        val memberId = text("MID") ?: text("mid") ?: return null
        return DeviceCredentials(udid, deviceKey.hexToBytes(), memberId)
    }

    companion object {
        const val OK = "1"

        private val REASONS = mapOf(
            "0" to RegistrationRefused.Reason.BLOCKED,
            "104" to RegistrationRefused.Reason.WRONG_NUMBER,
            "121" to RegistrationRefused.Reason.WRONG_NUMBER,
            "122" to RegistrationRefused.Reason.WRONG_NUMBER,
            "107" to RegistrationRefused.Reason.EXPIRED,
            "108" to RegistrationRefused.Reason.WRONG_CODE,
            "124" to RegistrationRefused.Reason.WRONG_PIN,
        ) + listOf("113", "123", "129", "130", "133", "134", "135")
            .associateWith { RegistrationRefused.Reason.TOO_MANY_ATTEMPTS }

        fun parse(xml: String, function: String): ActivationReply {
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
            return ActivationReply(root, function)
        }
    }
}

private fun Element.child(name: String): Element? {
    val nodes = childNodes
    return (0 until nodes.length).map(nodes::item).firstOrNull { it is Element && it.tagName == name } as Element?
}

internal fun Element.text(name: String): String? = child(name)?.textContent?.trim()?.ifEmpty { null }

internal fun Response.excerpt() = body?.string().orEmpty().take(200).replace('\n', ' ')

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    if (length % 2 != 0 || any { it.digitToIntOrNull(16) == null }) throw IOException("not a hexadecimal number")
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
