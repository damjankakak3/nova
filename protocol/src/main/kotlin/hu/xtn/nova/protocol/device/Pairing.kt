package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame
import java.util.Base64

/**
 * The QR code that a computer or tablet shows to be linked:
 * `viber://auth?u=<device id>&k=<key>&v=<version>`
 */
class PairingCode private constructor(internal val udid: ByteArray, internal val key: ByteArray, internal val version: Int) {
    companion object {
        private val LINK = Regex("""viber://(?:auth|activate_secondary)/?\?(.+)""", RegexOption.IGNORE_CASE)
        private val UDID = Regex("[0-9a-fA-F]{40}")
        private val KEY = Regex("[0-9a-zA-Z_-]{43}")

        /** Older codes need a secret from the phone's activation, which is not kept. */
        private const val MIN_VERSION = 2

        /** Returns null for anything that is not a code this app can confirm. */
        fun parse(text: String): PairingCode? {
            val query = LINK.matchEntire(text.trim())?.groupValues?.get(1) ?: return null
            val values = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            val udid = values["u"]?.takeIf { UDID.matches(it) } ?: return null
            val key = values["k"]?.trimEnd('.', '=')?.takeIf { KEY.matches(it) } ?: return null // "." stands for "="
            val version = values["v"]?.toIntOrNull()?.takeIf { it >= MIN_VERSION } ?: return null
            return PairingCode(
                udid = udid.chunked(2) { it.toString().toInt(16).toByte() }.toByteArray(),
                key = Base64.getUrlDecoder().decode(key),
                version = version,
            )
        }
    }
}

/** Links the device that shows [code]. Answered by [PairingReply], and later by [DeviceLinked] or [PairingFailed]. */
fun confirmPairing(code: PairingCode, sequence: Long): Frame = frame(285) {
    raw(code.udid)
    u32(sequence)
    u16(0) // activation secret of older codes
    i32(code.version)
    raw(code.key)
}

/** An accepted device is not linked yet; wait for [DeviceLinked]. */
class PairingReply(val sequence: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 286

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(40) // both udids
            PairingReply(u32(), u32() == 0L)
        }
    }
}

/** A device wants to be linked and waits until its QR code is scanned. Confirm it with [pairingRequestAck]. */
class PairingRequest(val token: Long, val deviceUdid: ByteArray, val kind: DeviceKind, val name: String) {
    companion object {
        const val TYPE = 283

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            PairingRequest(u64(), raw(20), DeviceKind.of(u16()), string())
        }
    }
}

fun pairingRequestAck(request: PairingRequest): Frame = frame(284) { u64(request.token).raw(request.deviceUdid) }

/** The end of a pairing. Confirm it with [deviceLinkedAck]; the list of devices has changed if [isLinked]. */
class DeviceLinked(val token: Long, val deviceUdid: ByteArray, val isLinked: Boolean) {
    companion object {
        const val TYPE = 287

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            DeviceLinked(u64(), raw(20), u32() == 0L)
        }
    }
}

fun deviceLinkedAck(event: DeviceLinked): Frame = frame(288) { u64(event.token).raw(event.deviceUdid) }

/** The other device could not finish signing in. That device confirms it with [pairingFailedAck], the phone does not need to. */
class PairingFailed(val token: Long, val isVersionMismatch: Boolean) {
    companion object {
        const val TYPE = 722
        private const val VERSION_MISMATCH = 2L

        fun read(body: ByteArray) = with(ByteReader(body)) {
            PairingFailed(u64(), u32() == VERSION_MISMATCH)
        }
    }
}

fun pairingFailedAck(event: PairingFailed): Frame = frame(723) { u64(event.token) }
