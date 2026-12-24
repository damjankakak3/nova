package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** One authenticated, encrypted connection to Viber. Once it fails or is closed, open a new one. */
class ViberConnection private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val cipher: RecordCipher,
    /** This connection's id; it is also half of the nonce of group messages. */
    val clientId: Long,
    val keepAliveSeconds: Int,
) : Closeable {
    private val writing = Mutex()
    private var counter = 1L

    /**
     * Everything the server sends. Collect it once; it fails with [IOException] when the connection ends,
     * and the connection ends when collecting stops, because only closing the socket interrupts a read.
     */
    val frames: Flow<Frame> = channelFlow {
        launch(Dispatchers.IO) {
            try {
                while (true) {
                    val envelope = Envelope.open(cipher.open(input.readRecord()))
                    if (envelope.clientId != clientId) throw MalformedMessage("message for another connection")
                    send(envelope.frame)
                }
            } catch (failure: IOException) {
                ensureActive() // closing the socket on purpose is not a failure
                throw failure
            }
        }
        awaitClose { socket.close() }
    }

    suspend fun send(frame: Frame) = writing.withLock {
        withContext(Dispatchers.IO) {
            socket.getOutputStream().write(cipher.seal(Envelope.seal(frame, clientId, ++counter)))
        }
    }

    override fun close() = socket.close()

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val LOGIN_TIMEOUT_MS = 10_000

        /** @throws LoginRejected when the server answered but does not let this device in. */
        suspend fun open(
            credentials: DeviceCredentials,
            profile: DeviceProfile,
            startupCounter: Long,
            server: ServerAddress = ServerAddress.KNOWN.first(),
        ): ViberConnection = withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.connect(InetSocketAddress(server.host, server.port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = LOGIN_TIMEOUT_MS
                logIn(socket, credentials, profile, startupCounter).also { socket.soTimeout = 0 }
            } catch (failure: Throwable) {
                socket.close()
                throw failure
            }
        }

        private suspend fun logIn(
            socket: Socket,
            credentials: DeviceCredentials,
            profile: DeviceProfile,
            startupCounter: Long,
        ): ViberConnection {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = socket.getOutputStream()

            output.write(plain(Login.hello(credentials, System.currentTimeMillis()), counter = 0))
            val keys = ChannelKeys.derive(credentials, Login.nonce(readPlain(input).expect(Login.CHALLENGE)))
            output.write(plain(Login.answer(credentials, profile, keys.loginProof, startupCounter), counter = 1))

            // A refusal comes unencrypted and in place of the acknowledgement.
            val acknowledgement = readPlain(input)
            if (acknowledgement.type == LoginReply.TYPE) {
                throw LoginRejected(LoginRejected.Reason.of(LoginReply.read(acknowledgement.body).status))
            }
            acknowledgement.expect(Login.CHALLENGE_ACCEPTED)

            val cipher = RecordCipher(keys)
            val envelope = Envelope.open(cipher.open(input.readRecord()))
            val reply = LoginReply.read(envelope.frame.expect(LoginReply.TYPE))
            if (reply.status != 0) throw LoginRejected(LoginRejected.Reason.of(reply.status))
            if (reply.clientId == 0L || reply.clientId != envelope.clientId) throw MalformedMessage("client id mismatch")
            return ViberConnection(socket, input, cipher, reply.clientId, reply.keepAliveSeconds).apply {
                if (reply.wantsIdentityKey) send(identityKey(profile.identityKey))
            }
        }

        private fun plain(frame: Frame, counter: Long): ByteArray {
            val payload = Envelope.seal(frame, clientId = 0, counter)
            return lengthPrefix(payload.size + 2) + payload
        }

        private fun readPlain(input: DataInputStream): Frame {
            val record = input.readRecord()
            return Envelope.open(record.copyOfRange(2, record.size)).frame
        }

        /** Every record starts with its own total length. */
        private fun DataInputStream.readRecord(): ByteArray {
            val prefix = ByteArray(2).also(::readFully)
            val length = (prefix[0].toInt() and 0xff) or ((prefix[1].toInt() and 0xff) shl 8)
            if (length < 2) throw MalformedMessage("record length $length")
            return prefix.copyOf(length).also { readFully(it, 2, length - 2) }
        }

        private fun lengthPrefix(length: Int) = byteArrayOf(length.toByte(), (length shr 8).toByte())
    }
}
