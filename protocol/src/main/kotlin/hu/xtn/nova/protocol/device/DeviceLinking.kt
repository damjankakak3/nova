package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.account.ActivationReply
import hu.xtn.nova.protocol.account.ActivationServer
import hu.xtn.nova.protocol.account.RegistrationRefused
import hu.xtn.nova.protocol.account.toHex
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.e2e.DeviceKeys
import hu.xtn.nova.protocol.e2e.PreKey
import hu.xtn.nova.protocol.e2e.PreKeyStockRequest
import hu.xtn.nova.protocol.e2e.preKeyStock
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import hu.xtn.nova.protocol.transport.DeviceRole
import hu.xtn.nova.protocol.transport.KeepAlive
import hu.xtn.nova.protocol.transport.LoginRejected
import hu.xtn.nova.protocol.transport.ServerAddress
import hu.xtn.nova.protocol.transport.ViberConnection
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.UUID

/** An account that this device has been linked to. */
class LinkedAccount(
    val credentials: DeviceCredentials,
    /** With the identity key of the account, which its devices share. */
    val keys: DeviceKeys,
    /** Handed out to the server already. */
    val preKeys: List<PreKey>,
    val callingCode: String,
    /** In international format, or empty if the server has not told. */
    val phone: String,
    /** How often this device has logged in meanwhile. */
    val logins: Long,
)

/** Nobody has scanned the code in time. */
class LinkingCodeExpired : IOException("the code has expired")

/**
 * Links this device to an account, as a computer is linked to it: the phone stays signed in, and both get all messages.
 * It passes for Viber for Linux, because a computer needs no phone number and there can be several of them.
 *
 * First the device logs in without an account and shows a code. Once the phone has scanned it, the server sends what the
 * device needs to activate itself. It then logs in properly, and the phone sends it the identity key of the account.
 *
 * [http] must not follow redirects itself. The phone lists this device as [name].
 */
class DeviceLinking(
    http: OkHttpClient,
    name: String,
    private val servers: List<ServerAddress> = ServerAddress.KNOWN,
    private val log: (String, Throwable?) -> Unit,
) {
    private val server = ActivationServer(http) {
        header("User-Agent", USER_AGENT)
        header("x-client-type", "linux")
        header("x-client-os", "Linux_Arch Linux")
        header("x-client-version", DeviceRole.LINKED.appVersion)
        header("x-client-device", "desktop")
        header("x-request-id", UUID.randomUUID().toString())
        header("Accept-Language", "en-US,*")
    }

    private val fallback = PreKey.generate()
    private val profile = DeviceProfile.linked(name, DeviceProfile.NO_KEY, fallback.key.public, fallback.ratchet.public)
    private val preKeys = mutableListOf<PreKey>()
    private var logins = 0L

    /**
     * Returns once the phone has scanned the code that [onCode] was given, and [onScanned] tells when that happens.
     * @throws LinkingCodeExpired when that takes too long.
     */
    suspend fun link(onCode: (code: String) -> Unit, onScanned: () -> Unit): LinkedAccount = try {
        val (udid, lifetimeMs) = announce()
        val key = KeyPair.generate()
        val approval = awaitApproval(udid, lifetimeMs) { onCode(linkingCode(udid, key)) }
        onScanned()
        val credentials = activate(udid, approval, approval.activationCode(key))
        val identity = awaitIdentity(credentials, key)
        val phone = approval.phone.ifEmpty { null }?.let { "+${approval.callingCode}$it" }.orEmpty()
        LinkedAccount(credentials, DeviceKeys(identity, fallback), preKeys, approval.callingCode, phone, logins)
    } catch (failure: MalformedMessage) {
        throw IOException("the server sent something unreadable", failure)
    } catch (failure: DecryptionFailed) {
        throw IOException("what the phone sent cannot be decrypted", failure)
    }

    /** Tells the server about this device. Returns its new id and for how long the server waits for the phone. */
    private suspend fun announce(): Pair<ByteArray, Long> {
        repeat(MAX_IDS) {
            val udid = randomBytes(DeviceCredentials.UDID_SIZE)
            val reply = post(
                "SecondaryPreRegister",
                "UDID" to udid.toHex(), "PushToken" to "", "DeviceType" to profile.model, "SystemVersion" to systemVersion,
                "System" to profile.role.system, "ViberVersion" to profile.role.appVersion, "Language" to LANGUAGE,
            )
            if (reply.status == ActivationReply.OK) {
                val seconds = reply.text("QRCodeTTL")?.toLongOrNull() ?: 600
                return udid to seconds.coerceIn(60, 900) * 1000
            }
            if (reply.status != ID_TAKEN) throw reply.refusal()
        }
        throw IOException("the server accepts no id for this device")
    }

    private suspend fun awaitApproval(udid: ByteArray, lifetimeMs: Long, onConnected: () -> Unit): LinkApproved {
        var isShown = false
        return receive(
            DeviceCredentials.unlinked(udid), lifetimeMs, { KeepAlive.waiting(System.currentTimeMillis()) },
            // The code is of no use before the server knows this device, so the first connection has to work.
            canRetry = { isShown && it !is LoginRejected },
            onConnected = {
                if (!isShown) onConnected()
                isShown = true
            },
        ) { frame ->
            when (frame.type) {
                LinkApproved.TYPE -> LinkApproved.read(frame.body).also { send(linkApprovedAck(it)) }
                PairingFailed.TYPE -> {
                    val failed = PairingFailed.read(frame.body)
                    send(pairingFailedAck(failed))
                    throw RegistrationRefused(
                        RegistrationRefused.Reason.OTHER, if (failed.isVersionMismatch) "version mismatch" else "failed", "linking",
                    )
                }
                else -> null
            }
        } ?: throw LinkingCodeExpired()
    }

    private suspend fun activate(udid: ByteArray, approval: LinkApproved, code: String): DeviceCredentials {
        val registered = post(
            "RegisterUser",
            "PhoneNumber" to approval.phone, "PushToken" to "", "CountryIDDCode" to approval.callingCode, "UDID" to udid.toHex(),
            "DeviceType" to profile.model, "SystemVersion" to systemVersion, "System" to profile.role.system,
            "ViberVersion" to profile.role.appVersion, "SecondaryDevice" to "1", "Language" to LANGUAGE,
            "SecureMessaging" to "1", "SixDigitsCode" to "1", "SecondaryPreReg" to "1",
        )
        if (registered.status != ActivationReply.OK) throw registered.refusal()
        val activated = post(
            "ActivateUser",
            "UDID" to udid.toHex(), "ActivationCode" to code, "ProtocolVersion" to "51", "Language" to LANGUAGE,
            "System" to profile.role.system,
        )
        if (activated.status != ActivationReply.OK) throw activated.refusal()
        return activated.credentials(udid) ?: throw IOException("the server linked this device but sent no credentials")
    }

    /** The phone sends the key when the server tells it that the new device has logged in. */
    private suspend fun awaitIdentity(credentials: DeviceCredentials, key: KeyPair): KeyPair {
        var refusals = 0
        return receive(
            credentials, IDENTITY_TIMEOUT_MS,
            { KeepAlive.request(System.currentTimeMillis(), 0, isInForeground = true, DeviceRole.LINKED) },
            // The account may take a moment to know its new device.
            canRetry = { it !is LoginRejected || ++refusals <= MAX_REFUSALS },
        ) { frame ->
            when (frame.type) {
                SharedIdentity.TYPE -> {
                    val shared = SharedIdentity.read(frame.body)
                    shared.open(key).also { send(sharedIdentityAck(shared)) }
                }
                PreKeyStockRequest.TYPE -> {
                    val request = PreKeyStockRequest.read(frame.body)
                    val fresh = List(request.count) { PreKey.generate() }
                    preKeys += fresh
                    send(preKeyStock(request.token, fresh))
                    null
                }
                else -> null // not confirmed, so the server repeats it after the next login
            }
        } ?: throw IOException("the phone has not sent the key of the account")
    }

    /** Stays connected until [read] has found what it waits for. Returns null if that takes longer than [timeoutMs]. */
    private suspend fun <T : Any> receive(
        credentials: DeviceCredentials,
        timeoutMs: Long,
        keepAlive: () -> Frame,
        canRetry: (IOException) -> Boolean,
        onConnected: () -> Unit = {},
        read: suspend ViberConnection.(Frame) -> T?,
    ): T? = withTimeoutOrNull(timeoutMs) {
        var found: T? = null
        while (found == null) {
            try {
                val address = servers[(logins % servers.size).toInt()]
                ViberConnection.open(credentials, profile, ++logins, address).use { connection ->
                    onConnected()
                    found = coroutineScope {
                        val signsOfLife = launch {
                            while (true) {
                                connection.send(keepAlive())
                                delay(KEEP_ALIVE_MS)
                            }
                        }
                        connection.frames.mapNotNull {
                            log("linking: received $it", null)
                            connection.read(it)
                        }.first().also { signsOfLife.cancel() }
                    }
                }
            } catch (failure: IOException) {
                if (failure is RegistrationRefused || !canRetry(failure)) throw failure
                log("linking: connection lost", failure)
                delay(RETRY_MS)
            }
        }
        found
    }

    private suspend fun post(function: String, vararg fields: Pair<String, String>): ActivationReply {
        val document = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<${function}Request>\n")
            for ((tag, value) in fields) append("    <$tag>$value</$tag>\n")
            append("</${function}Request>\n")
        }
        return server.post(ADDRESS, function, document).also { log("linking: $function answered with ${it.status}", null) }
    }

    private companion object {
        const val ADDRESS = "https://activations-dtp.viber.com/viber/viber.php"
        const val USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) QtWebEngine/6.10.2 Chrome/134.0.0.0 Safari/537.36"
        const val LANGUAGE = "en"
        const val ID_TAKEN = "119"
        const val MAX_IDS = 3
        const val MAX_REFUSALS = 5
        const val KEEP_ALIVE_MS = 60_000L
        const val RETRY_MS = 2_000L
        const val IDENTITY_TIMEOUT_MS = 90_000L

        /** As much of it as the official app sends. */
        val systemVersion = DeviceProfile.LINUX_VERSION.take(20)
    }
}
