package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.wire.ByteReader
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
import java.net.InetAddress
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

        private const val MAX_REDIRECTS = 3

        /**
         * Follows the server to another one if it wants that, as it does with linked devices. Those get the address book
         * of the phone again unless [addressBookRevision] is that of the last one they got.
         * @throws LoginRejected when the server answered but does not let this device in.
         */
        suspend fun open(
            credentials: DeviceCredentials,
            profile: DeviceProfile,
            startupCounter: Long,
            server: ServerAddress = ServerAddress.KNOWN.first(),
            addressBookRevision: Int = 1,
        ): ViberConnection {
            var address = server
            repeat(MAX_REDIRECTS) {
                try {
                    return connect(credentials, profile, startupCounter, address, addressBookRevision)
                } catch (redirect: Redirected) {
                    address = redirect.server
                }
            }
            throw IOException("the servers redirected too many times")
        }

        private suspend fun connect(
            credentials: DeviceCredentials,
            profile: DeviceProfile,
            startupCounter: Long,
            server: ServerAddress,
            addressBookRevision: Int,
        ): ViberConnection = withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.connect(InetSocketAddress(server.host, server.port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = LOGIN_TIMEOUT_MS
                logIn(socket, credentials, profile, startupCounter, addressBookRevision).also { socket.soTimeout = 0 }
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
            addressBookRevision: Int,
        ): ViberConnection {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = socket.getOutputStream()

            output.write(plain(Login.hello(credentials, profile.role, addressBookRevision, System.currentTimeMillis()), counter = 0))
            val keys = ChannelKeys.derive(credentials, Login.nonce(readAnswer(input).expect(Login.CHALLENGE)), profile.role)
            output.write(plain(Login.answer(credentials, profile, keys.loginProof, startupCounter, addressBookRevision), counter = 1))

            readAnswer(input).expect(Login.CHALLENGE_ACCEPTED)

            val cipher = RecordCipher(keys)
            val envelope = Envelope.open(cipher.open(input.readRecord()))
            val reply = LoginReply.read(envelope.frame.expect(LoginReply.TYPE))
            if (reply.status != 0) throw LoginRejected(LoginRejected.Reason.of(reply.status))
            if (reply.clientId == 0L || reply.clientId != envelope.clientId) throw MalformedMessage("client id mismatch")
            return ViberConnection(socket, input, cipher, reply.clientId, reply.keepAliveSeconds).apply {
                // A device that is being linked has none until the phone has shared it.
                if (reply.wantsIdentityKey && !profile.identityKey.contentEquals(DeviceProfile.NO_KEY)) {
                    send(identityKey(profile.identityKey))
                }
            }
        }

        private fun plain(frame: Frame, counter: Long): ByteArray {
            val payload = Envelope.seal(frame, clientId = 0, counter)
            return lengthPrefix(payload.size + 2) + payload
        }

        /** Reads the next step of the login. A refusal or a redirect comes in its place, unencrypted as well. */
        private fun readAnswer(input: DataInputStream): Frame {
            val record = input.readRecord()
            val frame = Envelope.open(record.copyOfRange(2, record.size)).frame
            when (frame.type) {
                LoginReply.TYPE -> throw LoginRejected(LoginRejected.Reason.of(LoginReply.read(frame.body).status))
                Redirected.TYPE -> throw Redirected.read(frame.body)
            }
            return frame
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

/** The server names others that this device should use instead. */
private class Redirected(val server: ServerAddress) : IOException("redirected to $server") {
    companion object {
        const val TYPE = 10

        fun read(body: ByteArray): Redirected = with(ByteReader(body)) {
            val servers = list(6) {
                val address = raw(4).reversedArray()
                ServerAddress(InetAddress.getByAddress(address).hostAddress!!, u16())
            }
            Redirected(servers.firstOrNull() ?: throw MalformedMessage("redirected to nowhere"))
        }
    }
}
