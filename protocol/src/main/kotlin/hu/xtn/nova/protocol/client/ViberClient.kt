package hu.xtn.nova.protocol.client

import hu.xtn.nova.protocol.transport.DeviceCredentials
import hu.xtn.nova.protocol.transport.DeviceProfile
import hu.xtn.nova.protocol.transport.KeepAlive
import hu.xtn.nova.protocol.transport.LoginRejected
import hu.xtn.nova.protocol.transport.ServerAddress
import hu.xtn.nova.protocol.transport.ViberConnection
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ConnectionState {
    /** Stopped, or waiting until [retryAtMs]. */
    data class Offline(val retryAtMs: Long? = null) : ConnectionState
    data object Connecting : ConnectionState
    class Online(val clientId: Long, val server: ServerAddress, val sinceMs: Long) : ConnectionState

    /** The server no longer accepts this device. Nothing but signing in again helps. */
    class SignedOut(val reason: LoginRejected.Reason) : ConnectionState
}

/** Why a connection could not be made or ended. */
class ConnectionFailure(val cause: Exception, val atMs: Long)

/** The last time the server answered a keep-alive, and how long that took. */
class ServerCheck(val atMs: Long, val roundTripMs: Long)

/** What the client needs to remember between runs. */
interface ClientStore {
    /** Returns a higher number on every call, also after a restart. */
    suspend fun nextStartupCounter(): Long
    suspend fun communitiesCursor(): Long

    /** The revision of the last address book that the phone of a linked device has shared. */
    suspend fun addressBookRevision(): Int
}

/**
 * Keeps this device connected and distributes what the server sends.
 *
 * A frame goes to the [request] waiting for it, if there is one, and otherwise to the handler registered
 * with [on]. Handlers run one at a time in the order the frames arrived, so messages are stored in
 * order; a handler that needs an answer from the server must launch that part, or it would wait for itself.
 */
class ViberClient(
    private val credentials: DeviceCredentials,
    private val profile: DeviceProfile,
    private val store: ClientStore,
    /** Which server to use after this many failures in a row. */
    private val chooseServer: (failures: Int) -> ServerAddress = { ServerAddress.KNOWN[it % ServerAddress.KNOWN.size] },
    /** Called when something arrives or the connection breaks, as a sleeping device may stop again right away. */
    private val stayAwake: () -> Unit = {},
    /** Told about every message in either direction, for finding faults. */
    private val trace: (() -> String) -> Unit = {},
    private val log: (String, Throwable?) -> Unit,
) {
    private class Waiter(val match: (Frame) -> Boolean) {
        val reply = CompletableDeferred<Frame>()
    }

    private val handlers = HashMap<Int, suspend (ByteArray) -> Unit>()
    private val waiters = CopyOnWriteArrayList<Waiter>()
    private val wakeUps = Channel<Unit>(Channel.CONFLATED)
    private val sequence = AtomicLong(System.currentTimeMillis() / 1000)
    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Offline())
    private val _lastFailure = MutableStateFlow<ConnectionFailure?>(null)
    private val _lastCheck = MutableStateFlow<ServerCheck?>(null)

    @Volatile
    private var isInForeground = false

    @Volatile
    private var connection: ViberConnection? = null
    private var job: Job? = null

    val state: StateFlow<ConnectionState> = _state.asStateFlow()
    val lastFailure: StateFlow<ConnectionFailure?> = _lastFailure.asStateFlow()
    val lastCheck: StateFlow<ServerCheck?> = _lastCheck.asStateFlow()

    /** Registers the only handler of a message type. Register all of them before [start]. */
    fun on(type: Int, handle: suspend (body: ByteArray) -> Unit) {
        check(handlers.put(type, handle) == null) { "message $type already has a handler" }
    }

    fun start(scope: CoroutineScope) {
        val previous = job
        if (previous?.isActive == true) return
        job = scope.launch {
            previous?.join() // two connections of one device would throw each other out
            stayConnected()
        }
    }

    fun stop() {
        job?.cancel()
    }

    /**
     * Checks a connection that may have died unnoticed, or retries now instead of after the backoff.
     * Call it when the network changes or a timer fires in the background.
     */
    fun wakeUp() {
        wakeUps.trySend(Unit)
    }

    /** Tells the server whether the app is being used. This also does what [wakeUp] does. */
    fun setInForeground(isInForeground: Boolean) {
        this.isInForeground = isInForeground
        wakeUp()
    }

    /** Replaces the connection, because it runs over a network that is gone or to a server that is no longer wanted. */
    fun reconnect() {
        connection?.close()
        wakeUp()
    }

    /** Identifies a request or message; replies repeat it. */
    fun nextSequence(): Long = sequence.incrementAndGet() and 0x7fffffff

    suspend fun send(frame: Frame) {
        val current = connection ?: throw IOException("not connected")
        try {
            current.send(frame)
            trace { "sent $frame" }
        } catch (failure: IOException) {
            current.close() // the reader notices and reconnects
            throw failure
        }
    }

    /** Sends [frame] and returns the first message that [match] accepts. */
    suspend fun request(frame: Frame, timeoutMs: Long = REPLY_TIMEOUT_MS, match: (Frame) -> Boolean): Frame {
        val waiter = Waiter(match)
        waiters += waiter
        try {
            send(frame)
            return withTimeoutOrNull(timeoutMs) { waiter.reply.await() }
                ?: throw IOException("no reply to message ${frame.type}")
        } finally {
            waiters -= waiter
        }
    }

    /** Waits until the device is online, for work that cannot be done otherwise. */
    suspend fun awaitOnline(): ConnectionState.Online = state.first { it is ConnectionState.Online } as ConnectionState.Online

    private suspend fun stayConnected() {
        var failures = 0
        try {
            while (true) {
                _state.value = ConnectionState.Connecting
                try {
                    runConnection(chooseServer(failures)) { failures = 0 }
                } catch (rejected: LoginRejected) {
                    fail("login failed", rejected)
                    if (rejected.reason == LoginRejected.Reason.NOT_REGISTERED) {
                        _state.value = ConnectionState.SignedOut(rejected.reason)
                        return
                    }
                } catch (failure: IOException) {
                    fail("connection lost", failure)
                } catch (failure: MalformedMessage) {
                    fail("connection out of step", failure)
                }
                val pause = BACKOFF_MS[failures.coerceAtMost(BACKOFF_MS.lastIndex)]
                _state.value = ConnectionState.Offline(retryAtMs = System.currentTimeMillis() + pause)
                failures++
                withTimeoutOrNull(pause) { wakeUps.receive() }
            }
        } finally {
            if (_state.value !is ConnectionState.SignedOut) _state.value = ConnectionState.Offline()
        }
    }

    private fun fail(message: String, cause: Exception) {
        stayAwake()
        log(message, cause)
        _lastFailure.value = ConnectionFailure(cause, System.currentTimeMillis())
    }

    /** Returns only by throwing, when the connection ends. */
    private suspend fun runConnection(server: ServerAddress, onOnline: () -> Unit) {
        val opened = ViberConnection.open(credentials, profile, store.nextStartupCounter(), server, store.addressBookRevision())
        try {
            coroutineScope {
                val inbox = Channel<Frame>(Channel.UNLIMITED)
                launch { for (frame in inbox) handle(frame) }
                launch {
                    opened.frames.collect { frame ->
                        stayAwake()
                        trace { "received $frame" }
                        if (!answerWaiter(frame)) inbox.send(frame)
                    }
                }
                connection = opened
                keepAlive()
                _state.value = ConnectionState.Online(opened.clientId, server, sinceMs = System.currentTimeMillis())
                onOnline()
                while (true) {
                    withTimeoutOrNull(opened.keepAliveSeconds.coerceIn(30, LONGEST_SILENCE_S) * 1000L) { wakeUps.receive() }
                    keepAlive()
                }
            }
        } finally {
            connection = null
            opened.close()
            waiters.forEach { it.reply.completeExceptionally(IOException("connection lost")) }
        }
    }

    private suspend fun keepAlive() {
        val startedAt = System.nanoTime()
        request(KeepAlive.request(System.currentTimeMillis(), store.communitiesCursor(), isInForeground, profile.role)) { it.type == KeepAlive.Reply.TYPE }
        _lastCheck.value = ServerCheck(System.currentTimeMillis(), roundTripMs = (System.nanoTime() - startedAt) / 1_000_000)
    }

    private fun answerWaiter(frame: Frame): Boolean = waiters.any { !it.reply.isCompleted && it.accepts(frame) && it.reply.complete(frame) }

    /** One unexpected message must not take the connection down with it. */
    private fun Waiter.accepts(frame: Frame) = try {
        match(frame)
    } catch (failure: MalformedMessage) {
        log("cannot read $frame", failure)
        false
    }

    private suspend fun handle(frame: Frame) {
        val handler = handlers[frame.type] ?: return log("no handler for $frame", null)
        try {
            handler(frame.body)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log("cannot handle $frame", failure)
        }
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 15_000L

        /** The server asks for a sign of life every ten minutes, but quiet connections die sooner than that. */
        const val LONGEST_SILENCE_S = 300
        val BACKOFF_MS = longArrayOf(1_000, 2_000, 5_000, 15_000, 30_000, 60_000)
    }
}
