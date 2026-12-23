package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.crypto.hmacSha256
import hu.xtn.nova.protocol.wire.buildBytes

/** What the server knows this device by. */
class DeviceCredentials(
    val udid: ByteArray,
    val deviceKey: ByteArray,
    val memberId: String,
) {
    init {
        require(udid.size == UDID_SIZE && deviceKey.size == 32 && memberId.isNotBlank()) { "invalid device credentials" }
    }

    companion object {
        const val UDID_SIZE = 20
    }
}

/** Keys of one connection, derived from the device key and the nonce the server picked for this login. */
internal class ChannelKeys(
    val sendCipher: ByteArray,
    val receiveCipher: ByteArray,
    val sendMac: ByteArray,
    val receiveMac: ByteArray,
    /** Proves to the server that this device holds the device key. */
    val loginProof: ByteArray,
) {
    companion object {
        private val APP_SECRET = byteArrayOf(
            0x94, 0xfe, 0x84, 0xd2, 0xc9, 0x76, 0xe1, 0x2c, 0x5b, 0x40, 0xc8, 0xed, 0x8e, 0x0d, 0x33, 0x89,
            0x12, 0x6c, 0x6f, 0x15, 0x83, 0xab, 0x90, 0x44, 0xf2, 0x86, 0x02, 0xc1, 0xe6, 0x64, 0x64, 0xe9,
        )

        fun derive(credentials: DeviceCredentials, serverNonce: ByteArray): ChannelKeys {
            val deviceSecret = hmacSha256(APP_SECRET, credentials.udid, credentials.deviceKey)
            val master = hmacSha256(deviceSecret, serverNonce)
            return ChannelKeys(
                sendCipher = hmacSha256(master, label(42)),
                receiveCipher = hmacSha256(master, label(43)),
                sendMac = hmacSha256(master, label(44)),
                receiveMac = hmacSha256(master, label(45)),
                loginProof = hmacSha256(hmacSha256(deviceSecret, label(46)), credentials.udid, CLIENT_VERSION, serverNonce),
            )
        }

        private fun label(value: Long) = buildBytes { u32(value) }

        private fun byteArrayOf(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    }
}

/** Protocol version 0x33, platform 4 (Android) and build 0x011afb, as the login challenge expects them. */
internal val CLIENT_VERSION = buildBytes { u16(0x33).u16(4).u8(0xfb).u8(0x1a).u8(0x01) }
