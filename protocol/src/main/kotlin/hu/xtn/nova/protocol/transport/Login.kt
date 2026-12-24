package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import hu.xtn.nova.protocol.wire.frame
import java.io.IOException

/** How this device introduces itself at login. */
class DeviceProfile(
    val model: String,
    val osVersion: String,
    val sessionId: String,
    /** Public halves of the device's encryption identity and fallback pre-key pair. */
    val identityKey: ByteArray,
    val fallbackKey: ByteArray,
    val fallbackRatchetKey: ByteArray,
) {
    companion object {
        /** The official Android release this client passes for; [CLIENT_VERSION] is the same one in bytes. */
        const val APP_VERSION = "28.1.1.0"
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
    private const val GENERATION = 1
    private const val NOTIFICATIONS = 2L
    const val KEEP_ALIVE_MS = 5000

    /** Opens the exchange. The proof is empty because the server has not picked a nonce yet. */
    fun hello(credentials: DeviceCredentials, nowMs: Long): Frame = frame(0x59) {
        u32(0) // previous client id
        raw(credentials.udid)
        u8(FLAGS)
        u32(0)
        raw(ByteArray(32))
        u16(0x33) // protocol version
        u64(0)
        u16(GENERATION)
        u8(1) // Wi-Fi
        u16(0) // mobile network type
        u64(nowMs)
    }

    fun nonce(challenge: ByteArray): ByteArray = with(ByteReader(challenge, 4)) { raw(32) }

    /** [startupCounter] must be higher than in every earlier login of this device. */
    fun answer(credentials: DeviceCredentials, profile: DeviceProfile, proof: ByteArray, startupCounter: Long): Frame =
        frame(0x5b) {
            raw(credentials.udid)
            raw(CLIENT_VERSION)
            raw(proof)
            u8(FLAGS)
            u8(1) // Wi-Fi
            string("wlan0")
            string("02:00:00:00:00:00") // what Android reports to apps
            string(DeviceProfile.APP_VERSION)
            u16(0) // MCC and MNC of the mobile network, left empty
            u8(0)
            string("") // carrier
            string(profile.model)
            string("Android")
            string(profile.osVersion)
            u32(0)
            u64(0)
            u32(0x00330000)
            u16(0)
            u8(0)
            string("")
            u16(GENERATION)
            u16(0) // mobile network type
            string(profile.sessionId)
            raw(profile.identityKey)
            u32(NOTIFICATIONS)
            raw(profile.fallbackKey)
            raw(profile.fallbackRatchetKey)
            list(CAPABILITIES) { string(it) }
            u64(startupCounter)
            string("")
            string("")
        }

    private val CAPABILITIES = (
        "AD AG AL BD BL BV BzMC BzMS BzS1 BzSB BzSM CC CH CM CN CoCS CoCT CoDI CoDT CoML CoMR CoNI CoNL CoNO CoTN CoWP " +
            "D3 D4 DA DI DL DM EM GF HT IH L1 LN LS M2 MC MM MN O1 ON P10 PT PY RC RT SA SMA SN SSC TC VP2 VPI"
        ).split(' ')
}

/** Keeps the connection open; the server answers with its clock and the timestamp it was sent. */
object KeepAlive {
    private const val REQUEST = 6

    /** [isInForeground] is what makes an account online for the others. */
    fun request(timestampMs: Long, communitiesCursor: Long, isInForeground: Boolean): Frame = frame(REQUEST) {
        u8(0x10).u8(0)
        u64(timestampMs)
        u64(communitiesCursor)
        u8(if (isInForeground) 0 else 1)
        u16(Login.KEEP_ALIVE_MS)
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
