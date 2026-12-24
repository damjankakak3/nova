package hu.xtn.nova.call

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaRecorder
import hu.xtn.nova.protocol.call.BridgeTrack.SendQuality
import hu.xtn.nova.protocol.call.IceServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack.MediaType
import org.webrtc.PeerConnection
import org.webrtc.PeerConnection.PeerConnectionState
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.RtpTransceiver.RtpTransceiverDirection
import org.webrtc.RtpTransceiver.RtpTransceiverInit
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SessionDescription.Type
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The microphone, the camera and the connection of one call. Close it when the call is over. */
class CallMedia(private val context: Context, private val isConference: Boolean, private val listener: Listener) {
    /** Called on threads of WebRTC. */
    interface Listener {
        fun onCandidate(candidate: IceCandidate)
        fun onConnectionChange(state: PeerConnectionState)
        fun onData(message: String) = Unit
    }

    private val egl = EglBase.create()
    private val audioDevice = createAudioDevice()
    private val factory = createFactory()
    private val microphone = factory.createAudioSource(MediaConstraints())
    private val microphoneTrack: AudioTrack = factory.createAudioTrack("microphone", microphone)
    private val meter = QualityMeter()
    private val connection = checkNotNull(factory.createPeerConnection(configuration(emptyList(), true), Observer())) { "no connection" }
    private var dataChannel: DataChannel? = null
    private val _camera = MutableStateFlow<Camera?>(null)
    private val _videos = MutableStateFlow(emptyMap<String, VideoTrack>())

    /** For the views that draw the videos. */
    val eglContext: EglBase.Context get() = egl.eglBaseContext

    /** Null while it is switched off. */
    val camera: StateFlow<Camera?> = _camera.asStateFlow()

    /** What the others send, by media section. A track is there even if nothing is being sent in it. */
    val videos: StateFlow<Map<String, VideoTrack>> = _videos.asStateFlow()

    /** Adds the sections of an outgoing call: the microphone, the camera and the screen. */
    fun addDirectSections() {
        connection.addTrack(microphoneTrack, STREAMS)
        repeat(2) { connection.addTransceiver(MediaType.MEDIA_TYPE_VIDEO, RtpTransceiverInit(RtpTransceiverDirection.SEND_RECV, STREAMS)) }
        openDataChannel()
        sendCamera()
    }

    /** Adds the sections of a group call. The bridge tells which quality to send, until then nothing is sent. */
    fun addConferenceSections() {
        openDataChannel()
        connection.setBitrate(null, 500_000, null)
        connection.addTransceiver(MediaType.MEDIA_TYPE_AUDIO, RtpTransceiverInit(RtpTransceiverDirection.SEND_RECV, STREAMS))
            .sender.setTrack(microphoneTrack, false)
        val encoding = RtpParameters.Encoding(null, false, null).apply { numTemporalLayers = 3 }
        connection.addTransceiver(MediaType.MEDIA_TYPE_VIDEO, RtpTransceiverInit(RtpTransceiverDirection.SEND_RECV, STREAMS, listOf(encoding)))
        sendCamera()
    }

    private fun openDataChannel() {
        dataChannel = connection.createDataChannel("default", DataChannel.Init().apply { id = 0 })?.also { it.registerObserver(DataObserver(it)) }
    }

    /** Has to be known before the local description is set, as that is when the search for addresses begins. */
    fun setServers(servers: List<IceServer>, allowsPeerToPeer: Boolean) {
        connection.setConfiguration(configuration(servers, allowsPeerToPeer))
    }

    suspend fun createOffer(): String = create { connection.createOffer(it, constraints()) }

    /** Answers [offer] and starts using it. */
    suspend fun answer(offer: String): String {
        if (connection.signalingState() == PeerConnection.SignalingState.HAVE_LOCAL_OFFER) setLocal(Type.ROLLBACK, "")
        apply { connection.setRemoteDescription(it, SessionDescription(Type.OFFER, offer)) }
        if (!isConference) {
            if (connection.senders.none { it.track()?.id() == microphoneTrack.id() }) connection.addTrack(microphoneTrack, STREAMS)
            videoSections().forEach { it.direction = RtpTransceiverDirection.SEND_RECV }
            sendCamera()
        }
        val answer = create { connection.createAnswer(it, constraints()) }
        setLocal(Type.ANSWER, answer)
        return answer
    }

    suspend fun setLocalOffer(offer: String) = setLocal(Type.OFFER, offer)

    suspend fun setRemoteAnswer(answer: String) = apply { connection.setRemoteDescription(it, SessionDescription(Type.ANSWER, answer)) }

    private suspend fun setLocal(type: Type, sdp: String) = apply { connection.setLocalDescription(it, SessionDescription(type, sdp)) }

    /** Needs a remote description first. */
    fun addCandidate(candidate: IceCandidate) {
        connection.addIceCandidate(candidate)
    }

    /** Makes the next offer look for a new way to the other end. */
    fun restartIce() = connection.restartIce()

    fun setMicrophone(isOn: Boolean) {
        microphoneTrack.setEnabled(isOn)
        audioDevice.setMicrophoneMute(!isOn)
    }

    fun setCamera(isOn: Boolean) {
        if (isOn == (_camera.value != null) || isOn && Camera2Enumerator(context).deviceNames.isEmpty()) return
        val previous = _camera.value
        _camera.value = if (isOn) Camera(context, factory, eglContext) else null
        sendCamera()
        previous?.close()
    }

    private fun sendCamera() {
        val section = videoSections().firstOrNull() ?: return
        section.sender.setStreams(STREAMS)
        section.sender.setTrack(_camera.value?.track, false)
    }

    private fun videoSections(): List<RtpTransceiver> = connection.transceivers.filter { it.mediaType == MediaType.MEDIA_TYPE_VIDEO && !it.isStopped }

    /** The names of the sections this device sends its microphone and its camera in. */
    fun ownSections(): Pair<String?, String?> =
        connection.transceivers.firstOrNull { it.mediaType == MediaType.MEDIA_TYPE_AUDIO }?.mid to videoSections().firstOrNull()?.mid

    fun send(message: String) {
        dataChannel?.send(DataChannel.Buffer(ByteBuffer.wrap(message.toByteArray()), false))
    }

    fun setSendQuality(quality: SendQuality) {
        val sender = videoSections().firstOrNull()?.sender ?: return
        val parameters = sender.parameters
        for (encoding in parameters.encodings) {
            encoding.active = quality != SendQuality.OFF
            encoding.maxFramerate = 30
            encoding.scaleResolutionDownBy = if (quality == SendQuality.LOW) 2.0 else 1.0
            encoding.maxBitrateBps = when (quality) {
                SendQuality.HIGH -> 1_200_000
                SendQuality.MEDIUM -> 750_000
                SendQuality.LOW, SendQuality.OFF -> 200_000
            }
        }
        sender.parameters = parameters
    }

    /** Null if there is nothing to tell yet. Gives up soon, as whatever else happens to the call waits for this. */
    suspend fun quality(): CallQuality? = withTimeoutOrNull(1_000) {
        val report = suspendCancellableCoroutine { continuation -> connection.getStats { continuation.resume(it) } }
        meter.measure(report)
    }

    fun close() {
        connection.close()
        _videos.value = emptyMap()
        _camera.value?.close()
        _camera.value = null
        dataChannel?.dispose()
        connection.dispose()
        microphoneTrack.dispose()
        microphone.dispose()
        factory.dispose()
        audioDevice.release()
        egl.release()
    }

    private fun createAudioDevice(): JavaAudioDeviceModule {
        initialize(context)
        return JavaAudioDeviceModule.builder(context)
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioAttributes(VOICE)
            .setUseHardwareAcousticEchoCanceler(JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported())
            .setUseHardwareNoiseSuppressor(JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported())
            .createAudioDeviceModule()
    }

    private fun createFactory() = PeerConnectionFactory.builder()
        .setAudioDeviceModule(audioDevice)
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
        .createPeerConnectionFactory()

    private fun configuration(servers: List<IceServer>, allowsPeerToPeer: Boolean) =
        PeerConnection.RTCConfiguration(servers.flatMap { it.toWebRtc() }).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = if (allowsPeerToPeer) PeerConnection.IceTransportsType.ALL else PeerConnection.IceTransportsType.RELAY
            offerExtmapAllowMixed = true
            enableDscp = true
            if (isConference) {
                tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
                audioJitterBufferFastAccelerate = true
            }
        }

    private fun constraints() = MediaConstraints().apply {
        if (isConference) mandatory.add(MediaConstraints.KeyValuePair("VoiceActivityDetection", "false"))
    }

    private suspend fun create(start: (SdpObserver) -> Unit): String = suspendCancellableCoroutine { continuation ->
        start(object : SdpResult() {
            override fun onCreateSuccess(description: SessionDescription) = continuation.resume(description.description)
            override fun onCreateFailure(error: String?) = continuation.resumeWithException(IOException("no description: $error"))
        })
    }

    private suspend fun apply(start: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { continuation ->
        start(object : SdpResult() {
            override fun onSetSuccess() = continuation.resume(Unit)
            override fun onSetFailure(error: String?) = continuation.resumeWithException(IOException("description refused: $error"))
        })
    }

    private open class SdpResult : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetSuccess() = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = listener.onCandidate(candidate)
        override fun onConnectionChange(state: PeerConnectionState) = listener.onConnectionChange(state)

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? VideoTrack ?: return
            _videos.value += transceiver.mid to track
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(isReceiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private inner class DataObserver(private val channel: DataChannel) : DataChannel.Observer {
        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining())
            buffer.data.get(bytes)
            listener.onData(String(bytes))
        }

        override fun onBufferedAmountChange(previousAmount: Long) = Unit
        override fun onStateChange() = Unit
    }

    companion object {
        val VOICE: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

        /** Other clients expect this name. */
        private val STREAMS = listOf("dummy_stream")

        private var isInitialized = false

        @Synchronized
        private fun initialize(context: Context) {
            if (isInitialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
            )
            isInitialized = true
        }

        /** WebRTC refuses the whole list if a STUN address has parameters or a relay has no password. */
        private fun IceServer.toWebRtc(): List<PeerConnection.IceServer> = buildList {
            val stun = urls.filter { it.startsWith("stun") }.map { it.substringBefore('?') }
            if (stun.isNotEmpty()) add(PeerConnection.IceServer.builder(stun).createIceServer())
            if (isRelay) add(PeerConnection.IceServer.builder(urls.filter(::isRelayUrl)).setUsername(username).setPassword(credential).createIceServer())
        }
    }
}

private fun isRelayUrl(url: String) = url.startsWith("turn")

val IceServer.isRelay: Boolean get() = username.isNotEmpty() && credential.isNotEmpty() && urls.any(::isRelayUrl)
