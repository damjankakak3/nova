package hu.xtn.nova.protocol.device

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** A computer or tablet that is signed in to this account. */
class LinkedDevice(
    val udid: ByteArray,
    val kind: DeviceKind,
    /** Can be blank. */
    val name: String,
    val osVersion: String,
    val appVersion: String,
    val lastLoginMs: Long,
    val location: String,
)

enum class DeviceKind {
    COMPUTER,
    TABLET,
    OTHER,
    ;

    internal companion object {
        private val COMPUTERS = setOf(2, 4, 5, 6, 7, 31)
        private val TABLETS = setOf(20, 21, 32, 98)

        fun of(system: Int) = when (system) {
            in COMPUTERS -> COMPUTER
            in TABLETS -> TABLET
            else -> OTHER
        }
    }
}

/** Answered by [LinkedDevices], which has no sequence number: do not ask twice at the same time. */
fun linkedDevicesQuery(): Frame = frame(383)

class LinkedDevices(val isAccepted: Boolean, val devices: List<LinkedDevice>) {
    companion object {
        const val TYPE = 384

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val devices = list(42) { device() }
            LinkedDevices(isAccepted = u32OrDefault() == 0L, devices)
        }

        private fun ByteReader.device(): LinkedDevice {
            val udid = raw(20)
            val osName = string()
            val osVersion = string()
            val appVersion = string()
            val kind = DeviceKind.of(i32())
            val name = string().ifBlank { osName }
            return LinkedDevice(udid, kind, name, osVersion, appVersion, lastLoginMs = time(), location = string())
        }
    }
}

/**
 * Encrypted data from another device of this account. Nova cannot use it, but the server repeats it until it
 * is confirmed with [otherDeviceDataAck].
 */
class OtherDeviceData(val token: Long) {
    companion object {
        const val TYPE = 485

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            bytes32()
            skip(16) // authentication tag
            skip(56) // key
            skip(4) // sending client
            skip(2) // purpose
            OtherDeviceData(u64())
        }
    }
}

fun otherDeviceDataAck(udid: ByteArray, token: Long): Frame = frame(486) { raw(udid).u64(token) }

/**
 * What the phone knows about the keys of other people, signed by it, for a device that is linked to it. Nova asks the
 * server for keys itself, but this is repeated until it is confirmed with [peerKeyListAck].
 */
class PeerKeyList(val token: Long) {
    companion object {
        const val TYPE = 382

        fun read(body: ByteArray) = with(ByteReader(body)) {
            list32(43) {
                string() // phone number
                skip(1)
                skip(32) // key
                skip(8)
            }
            PeerKeyList(u64())
        }
    }
}

fun peerKeyListAck(token: Long): Frame = frame(347) { u64(token) }
