package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import hu.xtn.nova.protocol.wire.buildBytes
import hu.xtn.nova.protocol.wire.frame
import java.io.IOException

/** What a device is to its account. It passes for another official app as either, and the server treats the two differently. */
enum class DeviceRole(
    internal val system: String,
    /** The release of the official app; [version] is the same one in bytes. */
    internal val appVersion: String,
    build: Int,
    /** Protocol version 0x33, whether the device is linked, and what its app cannot do. */
    internal val features: Long,
    internal val network: Int,
    internal val networkInterface: String,
    internal val networkAddress: String,
    internal val notifications: Long,
    /** The kind of mobile network, which a computer does not have. */
    internal val mobileNetwork: Int,
    capabilities: String,
) {
    /** The one phone that an account is registered on. */
    PHONE(
        system = "Android",
        appVersion = DeviceProfile.APP_VERSION,
        build = 0x1afb,
        features = 0x00330000,
        network = 1, // Wi-Fi
        networkInterface = "wlan0",
        networkAddress = "02:00:00:00:00:00", // what Android reports to apps
        notifications = 2,
        mobileNetwork = 5000,
        capabilities = "AD AG AL BD BL BV BzMC BzMS BzS1 BzSB BzSM CC CH CM CN CoCS CoCT CoDI CoDT CoML CoMR CoNI CoNL CoNO CoTN CoWP " +
            "D3 D4 DA DI DL DM EM GF HT IH L1 LN LS M2 MC MM MN O1 ON P10 PT PY RC RT SA SMA SN SSC TC VP2 VPI",
    ),

    /** A device that is linked to that phone and leaves it signed in. It passes for Viber for Linux. */
    LINKED(
        system = "Linux",
        appVersion = "27.3.0",
        build = 0x5aaa,
        features = 0x00330492,
        network = 3,
        networkInterface = "eth0",
        networkAddress = "",
        notifications = 0,
        mobileNetwork = 0,
        capabilities = "AD AG AL AR BD BL BV BzMC BzMS BzS1 BzSM CC CH CM CN CoCT CoMR CoNI CoNL CoTN CoTU D2 D3 D4 DA DI DL EM GF HT " +
            "IH L1 M2 MM MN O1 ON P7 P8 PY RC RT SA SB SMA SN SSC TC",
    ),
    ;

    internal val version: ByteArray = buildBytes { u16(0x33).u16(4).u16(build).u8(1) }
    internal val capabilities: List<String> = capabilities.split(' ')
}

/** How this device introduces itself at login. */
class DeviceProfile(
    val model: String,
    val osVersion: String,
    val sessionId: String,
    /** Public halves of the device's encryption identity and fallback pre-key pair. */
    val identityKey: ByteArray,
    val fallbackKey: ByteArray,
    val fallbackRatchetKey: ByteArray,
    val role: DeviceRole = DeviceRole.PHONE,
) {
    companion object {
        /** The official Android release this client passes for. */
        const val APP_VERSION = "28.1.1.0"

        /** Stands for the identity key of a linked device until the phone has shared it. */
        internal val NO_KEY = ByteArray(32)

        /** A device that the phone lists as [name], of which only plain characters are kept as it is sent unencoded. */
        fun linked(name: String, identityKey: ByteArray, fallbackKey: ByteArray, fallbackRatchetKey: ByteArray): DeviceProfile {
            val plainName = name.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in " -_." }.trim()
            return DeviceProfile(
                "$plainName Linux (x86_64)", LINUX_VERSION, sessionId = "", identityKey, fallbackKey, fallbackRatchetKey, DeviceRole.LINKED,
            )
        }

        internal const val LINUX_VERSION = "Linux 6.12.0 x86_64"
    }
}

class LoginRejected(val reason: Reason) : IOException("login rejected: $reason") {
    enum class Reason(val code: Int) {
        TOO_MANY_CLIENTS(1),
        SERVER_BUSY(2),

        /** The account was signed out or registered on another phone; retrying cannot help. */
        NOT_REGISTERED(3),
        OUTDATED_CLIENT(4),
        REFUSED(5),
        UNKNOWN(-1),
        ;

        companion object {
            fun of(code: Int) = entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }
}

internal class LoginReply(val clientId: Long, val keepAliveSeconds: Int, val status: Int, private val extraFlags: Long = 0) {
    /** Set for a newly registered device, whose encryption identity the server does not know yet. */
    val wantsIdentityKey: Boolean get() = extraFlags and 0x100L != 0L

    companion object {
        const val TYPE = 2

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val clientId = u32()
            val keepAliveSeconds = u16()
            val status = u16()
            LoginReply(clientId, keepAliveSeconds, status, if (hasMore) extraFlags() else 0)
        }

        /** Skips what Nova does not use up to the flags; an older, shorter reply simply has none. */
        private fun ByteReader.extraFlags(): Long = try {
            u16() // encoding
            bytes()
            u8()
            u8()
            repeat(9) { bytes() } // new number, encrypted numbers and media addresses
            u16()
            u32()
        } catch (_: MalformedMessage) {
            0
        }
    }
}

/** Tells the server the public half of this device's encryption identity. */
internal fun identityKey(publicKey: ByteArray): Frame = frame(308) { raw(publicKey) }

internal object Login {
    const val CHALLENGE = 0x5a
    const val CHALLENGE_ACCEPTED = 0x5c

    /** What the official app sends on a phone; 0x08 would say that this is an emulator. */
    private const val FLAGS = 0x03

    /** Opens the exchange. The proof is empty because the server has not picked a nonce yet. */
    fun hello(credentials: DeviceCredentials, role: DeviceRole, addressBookRevision: Int, nowMs: Long): Frame = frame(0x59) {
        u32(0) // previous client id
        raw(credentials.udid)
        u8(FLAGS)
        u32(0)
        raw(ByteArray(32))
        u16(0x33) // protocol version
        u64(0)
        u16(addressBookRevision)
        u8(role.network)
        u16(0) // mobile network type
        u64(nowMs)
    }

    fun nonce(challenge: ByteArray): ByteArray = with(ByteReader(challenge, 4)) { raw(32) }

    /** [startupCounter] must be higher than in every earlier login of this device. */
    fun answer(
        credentials: DeviceCredentials,
        profile: DeviceProfile,
        proof: ByteArray,
        startupCounter: Long,
        addressBookRevision: Int,
    ): Frame =
        frame(0x5b) {
            raw(credentials.udid)
            raw(profile.role.version)
            raw(proof)
            u8(FLAGS)
            u8(1) // Wi-Fi
            string(profile.role.networkInterface)
            string(profile.role.networkAddress)
            string(profile.role.appVersion)
            u16(0) // MCC and MNC of the mobile network, left empty
            u8(0)
            string("") // carrier
            string(profile.model)
            string(profile.role.system)
            string(profile.osVersion)
            u32(0)
            u64(0)
            u32(profile.role.features)
            u16(0)
            u8(0)
            string("")
            u16(addressBookRevision)
            u16(0) // mobile network type
            string(profile.sessionId)
            raw(profile.identityKey)
            u32(profile.role.notifications)
            raw(profile.fallbackKey)
            raw(profile.fallbackRatchetKey)
            list(profile.role.capabilities) { string(it) }
            u64(startupCounter)
            string("")
            string("")
        }
}

/** Keeps the connection open; the server answers with its clock and the timestamp it was sent. */
object KeepAlive {
    private const val REQUEST = 6

    /** [isInForeground] is what makes an account online for the others. */
    fun request(timestampMs: Long, communitiesCursor: Long, isInForeground: Boolean, role: DeviceRole = DeviceRole.PHONE): Frame =
        request(0x10, timestampMs, communitiesCursor, if (isInForeground) 0 else 1, role)

    /** From a device that waits to be linked and has no account yet. */
    internal fun waiting(timestampMs: Long): Frame = request(0x18, timestampMs, 0, 3, DeviceRole.LINKED)

    private fun request(flags: Int, timestampMs: Long, communitiesCursor: Long, mode: Int, role: DeviceRole) = frame(REQUEST) {
        u8(flags).u8(0)
        u64(timestampMs)
        u64(communitiesCursor)
        u8(mode)
        u16(role.mobileNetwork)
        repeat(6) { u32(0) }
    }

    class Reply(val serverTimeMs: Long, val echoedTimestampMs: Long?) {
        companion object {
            const val TYPE = 7

            fun read(body: ByteArray): Reply = with(ByteReader(body)) {
                skip(4)
                Reply(u64(), if (hasMore) u64() else null)
            }
        }
    }
}

internal fun Frame.expect(type: Int): ByteArray {
    if (this.type != type) throw MalformedMessage("expected message $type, got ${this.type}")
    return body
}
