package hu.xtn.nova.call

import android.content.Context
import android.util.Log
import hu.xtn.nova.protocol.call.CallStatus
import hu.xtn.nova.protocol.call.HangUpReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection.PeerConnectionState
import org.webrtc.VideoTrack
import java.io.IOException

enum class CallPhase { RINGING, CALLING, CONNECTING, CONNECTED, RECONNECTING, ENDED }

enum class CallEnd { HUNG_UP, NO_ANSWER, DECLINED, BUSY, UNREACHABLE, FORBIDDEN, ON_ANOTHER_DEVICE, FAILED }

/** Someone else in the call. */
data class CallPerson(
    val memberId: String,
    val presence: Presence = Presence.HERE,
    val isMicrophoneOn: Boolean = true,
    /** Null while they send no video. */
    val video: VideoTrack? = null,
    val isSpeaking: Boolean = false,
) {
    enum class Presence { INVITED, CONNECTING, HERE, ON_HOLD, BUSY, DECLINED, UNREACHABLE, LEFT }
}

data class CallState(
    val phase: CallPhase,
    val people: List<CallPerson> = emptyList(),
    val isMicrophoneOn: Boolean = true,
    val camera: Camera? = null,
    val connectedAt: Long? = null,
    /** Null until it has been measured. */
    val quality: CallQuality? = null,
    /** Set once the call has ended. */
    val end: CallEnd? = null,
)

/**
 * A call, from the first ring until it is over. Everything that happens to it, whether the user, the server
 * or WebRTC caused it, is a [step]; steps are worked through one after the other.
 */
abstract class Call(
    val chatId: Long,
    /** Null for a call from here, which gets its token from the server. */
    incomingToken: Long?,
    val isVideo: Boolean,
    protected val context: Context,
    protected val line: CallLine,
    protected val scope: CoroutineScope,
) {
    abstract val isGroup: Boolean
    val isIncoming = incomingToken != null

    /** 0 while the server has not given one. */
    @Volatile
    var token = incomingToken ?: 0L
        protected set

    private val _state = MutableStateFlow(CallState(if (isIncoming) CallPhase.RINGING else CallPhase.CALLING))
    val state: StateFlow<CallState> = _state.asStateFlow()

    protected var media: CallMedia? = null
        private set
    private val steps = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var watching: Job? = null
    private var reconnecting: Job? = null
    protected var reconnections = 0

    /** For the views that draw the videos; null before there is any. */
    val eglContext get() = media?.eglContext

    fun start() {
        scope.launch {
            for (step in steps) try {
                step()
            } catch (failure: IOException) {
                Log.w("Nova", "a step of a call failed", failure)
                end(CallEnd.FAILED, HangUpReason.ERROR)
            }
        }
        step { begin() }
        scope.launch {
            delay(RINGING_MS)
            if (state.value.phase in setOf(CallPhase.RINGING, CallPhase.CALLING)) end(CallEnd.NO_ANSWER, HangUpReason.TIMEOUT)
        }
        scope.launch {
            while (state.value.phase != CallPhase.ENDED) {
                delay(MEASURING_INTERVAL_MS)
                if (state.value.phase == CallPhase.CONNECTED) step { media?.quality()?.let { quality -> update { it.copy(quality = quality) } } }
            }
        }
    }

    protected fun step(action: suspend () -> Unit) {
        steps.trySend(action)
    }

    /** Runs a step for every new value of [values], until this is called again. */
    protected fun <T> watch(values: Flow<T>, action: suspend (T) -> Unit) {
        watching?.cancel()
        watching = scope.launch { values.collect { step { action(it) } } }
    }

    /** Rings the others, or prepares for an answer. */
    protected abstract suspend fun begin()

    protected abstract suspend fun answerNow(withVideo: Boolean)

    /** Looks for a new way to the others after the connection was lost. */
    protected abstract suspend fun reconnect()

    /** Tells the others which of the microphone and the camera are on. */
    protected abstract suspend fun announceTracks()

    protected open fun onCandidate(candidate: IceCandidate) = Unit
    protected open suspend fun onBridgeMessage(message: String) = Unit

    /** Says goodbye while the connection still exists. */
    protected open suspend fun beforeHangingUp() = Unit

    protected abstract suspend fun hangUp(reason: HangUpReason)

    fun answer(withVideo: Boolean) = step {
        if (state.value.phase != CallPhase.RINGING) return@step
        update { it.copy(phase = CallPhase.CONNECTING) }
        answerNow(withVideo)
    }

    fun decline() = end(CallEnd.DECLINED, HangUpReason.CANCELLED)

    fun hangUp() = end(CallEnd.HUNG_UP, if (state.value.phase == CallPhase.CALLING) HangUpReason.CANCELLED else HangUpReason.HUNG_UP)

    fun setMicrophone(isOn: Boolean) {
        update { it.copy(isMicrophoneOn = isOn) }
        step {
            applyMicrophone()
            announceTracks()
        }
    }

    protected open fun applyMicrophone() {
        media?.setMicrophone(state.value.isMicrophoneOn)
    }

    fun setCamera(isOn: Boolean) = step {
        val media = media ?: return@step
        media.setCamera(isOn)
        update { it.copy(camera = media.camera.value) }
        announceTracks()
    }

    fun flipCamera() {
        val camera = state.value.camera ?: return
        // A new state although the camera is the same, as the picture is mirrored only at the front.
        camera.flip { update { it.copy(camera = null) }; update { it.copy(camera = camera) } }
    }

    protected fun update(change: (CallState) -> CallState) = _state.update { if (it.phase == CallPhase.ENDED) it else change(it) }

    protected fun openMedia(isConference: Boolean, withVideo: Boolean): CallMedia {
        media?.close()
        val opened = CallMedia(context, isConference, MediaListener())
        media = opened
        opened.setCamera(withVideo)
        update { it.copy(camera = opened.camera.value) }
        applyMicrophone()
        return opened
    }

    private inner class MediaListener : CallMedia.Listener {
        override fun onCandidate(candidate: IceCandidate) = step { this@Call.onCandidate(candidate) }
        override fun onData(message: String) = step { onBridgeMessage(message) }
        override fun onConnectionChange(state: PeerConnectionState) = step { this@Call.onConnectionChange(state) }
    }

    private fun onConnectionChange(connection: PeerConnectionState) {
        when (connection) {
            PeerConnectionState.CONNECTED -> {
                reconnecting?.cancel()
                reconnections = 0
                update { it.copy(phase = CallPhase.CONNECTED, connectedAt = it.connectedAt ?: System.currentTimeMillis()) }
            }
            PeerConnectionState.DISCONNECTED, PeerConnectionState.FAILED -> {
                if (reconnecting?.isActive == true) return
                update { it.copy(phase = CallPhase.RECONNECTING) }
                reconnecting = scope.launch {
                    delay(PATIENCE_MS) // it often recovers by itself
                    step {
                        if (++reconnections > MAX_RECONNECTIONS) end(CallEnd.FAILED, HangUpReason.ERROR) else reconnect()
                    }
                }
            }
            else -> Unit
        }
    }

    /**
     * Ends the call at once for the user; the server hears of it as soon as the step in progress is done.
     * Without a [reason] it knows already.
     */
    fun end(end: CallEnd, reason: HangUpReason? = null) {
        val before = _state.value
        if (before.phase == CallPhase.ENDED) return
        if (!_state.compareAndSet(before, before.copy(phase = CallPhase.ENDED, end = end, camera = null, people = emptyList()))) return end(end, reason)
        step {
            watching?.cancel()
            reconnecting?.cancel()
            try {
                if (reason != null && token != 0L) {
                    beforeHangingUp()
                    hangUp(reason)
                }
            } finally {
                media?.close()
                media = null
                steps.cancel() // whatever is left has nothing to act on
            }
        }
    }

    companion object {
        private const val RINGING_MS = 60_000L
        private const val PATIENCE_MS = 3_000L
        private const val MEASURING_INTERVAL_MS = 2_000L
        private const val MAX_RECONNECTIONS = 3

        fun endOf(status: CallStatus): CallEnd = when (status) {
            CallStatus.BUSY -> CallEnd.BUSY
            CallStatus.DECLINED -> CallEnd.DECLINED
            CallStatus.UNREACHABLE -> CallEnd.UNREACHABLE
            CallStatus.FORBIDDEN -> CallEnd.FORBIDDEN
            CallStatus.ON_ANOTHER_DEVICE -> CallEnd.ON_ANOTHER_DEVICE
            CallStatus.TIMEOUT -> CallEnd.NO_ANSWER
            CallStatus.OK, CallStatus.FAILED, CallStatus.NO_SUCH_CALL -> CallEnd.FAILED
        }
    }
}
