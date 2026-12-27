package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.e2e.DeviceKeys
import hu.xtn.nova.protocol.e2e.PreKey
import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.buildBytes
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A signed-in device in a file, to move it to another installation without registering again. Whoever has the
 * file has the account. Only one installation can use it at a time.
 */
class SessionFile(
    val credentials: DeviceCredentials,
    val keys: DeviceKeys,
    val preKeys: List<PreKey>,
    /** Whether the device is linked to the account's phone rather than being it. */
    val isLinked: Boolean = false,
) {

    fun write(output: OutputStream) = ZipOutputStream(output).use { zip ->
        zip.putNextEntry(ZipEntry(CREDENTIALS))
        val properties = Properties()
        properties["udid"] = credentials.udid.toHex()
        properties["deviceKey"] = credentials.deviceKey.toHex()
        properties["memberId"] = credentials.memberId
        properties["linked"] = "$isLinked"
        properties.store(zip, null)
        zip.putNextEntry(ZipEntry(KEYS))
        zip.write(
            buildBytes {
                raw(MAGIC).raw(credentials.udid).raw(keys.identity.private)
                raw(keys.fallback.key.private).raw(keys.fallback.ratchet.private)
                list(preKeys) { raw(it.key.public).raw(it.key.private).raw(it.ratchet.private) }
            },
        )
        zip.closeEntry()
    }

    companion object {
        private const val CREDENTIALS = "credentials.properties"
        private const val KEYS = "local-peer-keys.bin"
        private val MAGIC = "VBPK0001".toByteArray(Charsets.US_ASCII)

        fun read(input: InputStream): SessionFile {
            var properties: Properties? = null
            var keys: ByteArray? = null
            ZipInputStream(input).use { zip ->
                for (entry in generateSequence(zip::getNextEntry)) when (entry.name) {
                    CREDENTIALS -> properties = Properties().apply { load(zip) }
                    KEYS -> keys = zip.readBytes()
                }
            }
            return try {
                parse(checkNotNull(properties), checkNotNull(keys))
            } catch (failure: RuntimeException) {
                throw IOException("not a session file", failure)
            }
        }

        private fun parse(properties: Properties, keys: ByteArray): SessionFile {
            fun property(name: String) = requireNotNull(properties.getProperty(name)) { "$name is missing" }
            val udid = property("udid").hexToBytes()
            val credentials = DeviceCredentials(udid, property("deviceKey").hexToBytes(), property("memberId"))
            return with(ByteReader(keys)) {
                require(raw(MAGIC.size).contentEquals(MAGIC) && raw(udid.size).contentEquals(udid)) { "the keys belong to another device" }
                val identity = KeyPair(raw(KeyPair.KEY_SIZE))
                val fallback = PreKey(KeyPair(raw(KeyPair.KEY_SIZE)), KeyPair(raw(KeyPair.KEY_SIZE)))
                val preKeys = list(96) {
                    skip(KeyPair.KEY_SIZE) // the public half
                    PreKey(KeyPair(raw(KeyPair.KEY_SIZE)), KeyPair(raw(KeyPair.KEY_SIZE)))
                }
                SessionFile(credentials, DeviceKeys(identity, fallback), preKeys, isLinked = properties.getProperty("linked") == "true")
            }
        }
    }
}
