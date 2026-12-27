package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.crypto.randomBytes
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.buildBytes
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The server's side of one login on the loopback interface. */
internal class FakeServer(
    private val credentials: DeviceCredentials,
    private val refuseWith: Int = 0,
    private val role: DeviceRole = DeviceRole.PHONE,
    /** The port of another server that the device is sent to. */
    private val redirectTo: Int? = null,
) : Closeable {
    private val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    val port: Int get() = listener.localPort

    /** Answers every message with what [reply] returns. */
    fun start(reply: (Frame) -> Frame?) {
        thread(isDaemon = true) {
            try {
                listener.accept().use { serve(it, reply) }
            } catch (_: IOException) {
                // the test closed the connection
            }
        }
    }

    private fun serve(socket: Socket, reply: (Frame) -> Frame?) {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        val nonce = randomBytes(32)
        // The device may have made up its id only now.
        val udid = input.readRecord().copyOfRange(HELLO_UDID, HELLO_UDID + DeviceCredentials.UDID_SIZE)
        output.write(plain(Frame(Login.CHALLENGE, ByteArray(4) + nonce)))
        input.readRecord()
        if (redirectTo != null) {
            return output.write(plain(Frame(10, buildBytes { u16(1).u32(0x7f000001).u16(redirectTo) })))
        }
        val status = buildBytes { u32(CLIENT_ID).u16(600).u16(refuseWith) }
        if (refuseWith != 0) return output.write(plain(Frame(LoginReply.TYPE, status)))
        output.write(plain(Frame(Login.CHALLENGE_ACCEPTED, ByteArray(0))))

        val client = ChannelKeys.derive(DeviceCredentials(udid, credentials.deviceKey, credentials.memberId), nonce, role)
        val cipher = RecordCipher(
            ChannelKeys(client.receiveCipher, client.sendCipher, client.receiveMac, client.sendMac, client.loginProof),
        )
        output.write(cipher.seal(envelope(Frame(LoginReply.TYPE, status))))
        while (true) {
            val payload = ByteReader(cipher.open(input.readRecord()))
            payload.skip(8)
            val type = payload.u16()
            payload.skip(8)
            reply(Frame(type, payload.rest()))?.let { output.write(cipher.seal(envelope(it))) }
        }
    }

    private fun envelope(frame: Frame) =
        buildBytes { u32(0x80030000).u32(CLIENT_ID).u16(frame.type).u32(0).u32(0).raw(frame.body) }

    private fun plain(frame: Frame) = envelope(frame).let { buildBytes { u16(it.size + 2).raw(it) } }

    private fun DataInputStream.readRecord(): ByteArray {
        val low = readUnsignedByte()
        val high = readUnsignedByte()
        val rest = ByteArray((high shl 8 or low) - 2).also(::readFully)
        return byteArrayOf(low.toByte(), high.toByte()) + rest
    }

    override fun close() = listener.close()

    companion object {
        const val CLIENT_ID = 0x11223344L

        /** Behind the length, the envelope and the previous client id. */
        private const val HELLO_UDID = 2 + 18 + 4
    }
}
