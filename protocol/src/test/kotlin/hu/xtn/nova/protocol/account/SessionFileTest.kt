package hu.xtn.nova.protocol.account

import hu.xtn.nova.protocol.e2e.DeviceKeys
import hu.xtn.nova.protocol.e2e.PreKey
import hu.xtn.nova.protocol.transport.DeviceCredentials
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.IOException

class SessionFileTest {
    @Test
    fun `reads what it wrote`() {
        val credentials = DeviceCredentials(ByteArray(20) { it.toByte() }, ByteArray(32) { 7 }, "member")
        val original = SessionFile(credentials, DeviceKeys.generate(), List(3) { PreKey.generate() })
        val bytes = ByteArrayOutputStream().also(original::write).toByteArray()

        val copy = SessionFile.read(bytes.inputStream())
        assertArrayEquals(credentials.udid, copy.credentials.udid)
        assertArrayEquals(credentials.deviceKey, copy.credentials.deviceKey)
        assertEquals("member", copy.credentials.memberId)
        assertArrayEquals(original.keys.identity.private, copy.keys.identity.private)
        assertArrayEquals(original.keys.fallback.ratchet.private, copy.keys.fallback.ratchet.private)
        assertEquals(original.preKeys.map { it.key.public.toHex() }, copy.preKeys.map { it.key.public.toHex() })
    }

    @Test
    fun `remembers whether the device is linked`() {
        val credentials = DeviceCredentials(ByteArray(20), ByteArray(32), "member")
        for (isLinked in listOf(true, false)) {
            val original = SessionFile(credentials, DeviceKeys.generate(), emptyList(), isLinked)
            val bytes = ByteArrayOutputStream().also(original::write).toByteArray()
            assertEquals(isLinked, SessionFile.read(bytes.inputStream()).isLinked)
        }
    }

    @Test
    fun `refuses other files`() {
        assertThrows<IOException> { SessionFile.read("not a zip".byteInputStream()) }
    }
}
