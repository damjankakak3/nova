package hu.xtn.nova.call

import android.content.Context
import hu.xtn.nova.protocol.call.CallAnswerReply
import hu.xtn.nova.protocol.call.CallAnswered
import hu.xtn.nova.protocol.call.CallKey
import hu.xtn.nova.protocol.call.CallPeer
import hu.xtn.nova.protocol.call.CallSignal
import hu.xtn.nova.protocol.call.CallStatus
import hu.xtn.nova.protocol.call.HangUpReason
import hu.xtn.nova.protocol.call.IceCandidate
import hu.xtn.nova.protocol.call.IceServer
import hu.xtn.nova.protocol.call.IncomingCall
import hu.xtn.nova.protocol.call.IncomingCallSignals
import hu.xtn.nova.protocol.call.PreCall
import hu.xtn.nova.protocol.call.answerCall
import hu.xtn.nova.protocol.call.sdpForPeer
import kotlinx.coroutines.CoroutineScope
import org.webrtc.VideoTrack

/** A call between two people, connected directly if both allow it and through a relay otherwise. */
class DirectCall(
    chatId: Long,
    incomingToken: Long?,
    private var peer: CallPeer,
    isVideo: Boolean,
    context: Context,
    line: CallLine,
    scope: CoroutineScope,
) : Call(chatId, incomingToken, isVideo, context, line, scope) {
    override val isGroup get() = false

    private var key: CallKey? = null
    private var iceServers = emptyList<IceServer>()
    private var allowsPeerToPeer = true

    /** The peer's offer, until it is answered. */
    private var openOffer: String? = null
    private var hasPendingOffer = false
    private var isAnswered = false

    /** Null once the peer's description is known and they can be used. */
    private var earlyCandidates: MutableList<IceCandidate>? = mutableListOf()

    /** Signals that overtook the offer, and with it the key to read them. */
    private val sealedSignals = mutableListOf<IncomingCallSignals>()
    private val ownCandidates = mutableListOf<IceCandidate>()

    private var isPeerMicrophoneOn = true
    private var isPeerCameraOn = isVideo && isIncoming
    private var isPeerScreenOn = false

    override suspend fun begin() {
        showPeer()
        if (isIncoming) return
        val media = openMedia(isConference = false, withVideo = isVideo)
        media.addDirectSections()
        val localOffer = media.createOffer()
        val offer = sdpForPeer(localOffer)
        key = CallKey(offer)
        val created = line.create(peer.memberId, offer, isVideo)
        token = created.token
        if (created.status != CallStatus.OK) return end(endOf(created.status))
        allowsPeerToPeer = created.allowsPeerToPeer
        useServers(created.iceServers)
        hasPendingOffer = true
        media.setLocalOffer(localOffer)
        watchVideos(media)
    }

    /** An early sign of the call that may lack most of it. */
    fun onPreCall(call: PreCall) = step { onRing(call.caller, call.offer) }

    fun onIncomingCall(call: IncomingCall) = step {
        iceServers = call.iceServers
        allowsPeerToPeer = call.allowsPeerToPeer
        onRing(call.caller, call.offer)
    }

    private suspend fun onRing(caller: CallPeer, offer: String?) {
        if (caller.clientId != 0) peer = caller
        if (offer == null || key != null) return
        key = CallKey(offer)
        openOffer = offer
        sealedSignals.toList().also { sealedSignals.clear() }.forEach { handle(it) }
    }

    override suspend fun answerNow(withVideo: Boolean) {
        isAnswered = true
        useServers(iceServers)
        val media = openMedia(isConference = false, withVideo)
        media.setServers(iceServers, isDirect)
        watchVideos(media)
        val answer = openOffer?.let { answerOffer(media, it) }
        line.send { answerCall(it, token, answer) }
        signal(listOfNotNull(CallSignal.Capabilities, answer?.let(CallSignal::Answer)) + trackState())
    }

    private suspend fun answerOffer(media: CallMedia, offer: String): String {
        openOffer = null
        hasPendingOffer = false
        val answer = sdpForPeer(media.answer(offer))
        useEarlyCandidates(media)
        return answer
    }

    /** Without a relay there would be no way at all, so the wish to hide the address comes second. */
    private val isDirect get() = allowsPeerToPeer && !(line.hidesAddress && iceServers.any { it.isRelay })

    private suspend fun useServers(known: List<IceServer>) {
        iceServers = if (known.any { it.isRelay }) known else line.iceServers(token).ifEmpty { known }
        media?.setServers(iceServers, isDirect)
    }

    fun onAnswerReply(reply: CallAnswerReply) {
        if (reply.status != CallStatus.OK) end(endOf(reply.status))
    }

    fun onAnswered(answered: CallAnswered) = step {
        if (isIncoming) return@step
        peer = answered.by
        isAnswered = true
        applyMicrophone()
        update { if (it.phase == CallPhase.CALLING) it.copy(phase = CallPhase.CONNECTING) else it }
        answered.answer?.let { acceptAnswer(it) }
        // Those sent while it rang may have gone to another device.
        signal(listOfNotNull(CallSignal.Candidates(ownCandidates.toList()).takeIf { ownCandidates.isNotEmpty() }) + trackState())
    }

    private suspend fun acceptAnswer(answer: String) {
        val media = media ?: return
        if (!hasPendingOffer) return // it comes both with the news that the call was answered and as a signal
        hasPendingOffer = false
        media.setRemoteAnswer(answer)
        useEarlyCandidates(media)
    }

    private fun useEarlyCandidates(media: CallMedia) {
        earlyCandidates?.forEach { media.addCandidate(it.toWebRtc()) }
        earlyCandidates = null
    }

    fun onSignals(signals: IncomingCallSignals) = step { handle(signals) }

    private suspend fun handle(sealed: IncomingCallSignals) {
        val signals = sealed.open(key)
        if (signals == null) {
            if (key == null) sealedSignals += sealed
            return
        }
        for (signal in signals) when (signal) {
            is CallSignal.Offer -> onOffer(signal.sdp)
            is CallSignal.Answer -> acceptAnswer(signal.sdp)
            is CallSignal.Candidates -> signal.candidates.forEach { earlyCandidates?.add(it) ?: media?.addCandidate(it.toWebRtc()) }
            is CallSignal.Microphone -> showPeer { isPeerMicrophoneOn = signal.isOn }
            is CallSignal.Video -> showPeer {
                isPeerCameraOn = signal.isCameraOn ?: isPeerCameraOn
                isPeerScreenOn = signal.isScreenOn ?: isPeerScreenOn
            }
            CallSignal.TrackStateRequest -> if (isAnswered) announceTracks()
            CallSignal.Capabilities -> Unit
        }
    }

    private suspend fun onOffer(offer: String) {
        val media = media
        when {
            !isAnswered || media == null -> openOffer = offer
            hasPendingOffer && !isIncoming -> Unit // both offered at once; the caller's offer wins
            else -> signal(listOf(CallSignal.Answer(answerOffer(media, offer))) + trackState())
        }
    }

    override suspend fun reconnect() {
        val media = media ?: return
        useServers(emptyList())
        media.restartIce()
        val offer = media.createOffer()
        hasPendingOffer = true
        media.setLocalOffer(offer)
        signal(listOf(CallSignal.Offer(sdpForPeer(offer))))
    }

    override fun onCandidate(candidate: org.webrtc.IceCandidate) = step {
        val found = IceCandidate(candidate.sdp, candidate.sdpMid.orEmpty(), candidate.sdpMLineIndex)
        ownCandidates += found
        signal(listOf(CallSignal.Candidates(listOf(found))))
    }

    /** Nobody is to hear the caller before the call was answered. */
    override fun applyMicrophone() {
        media?.setMicrophone(state.value.isMicrophoneOn && isAnswered)
    }

    override suspend fun announceTracks() {
        if (isAnswered) signal(trackState())
    }

    private fun trackState() = state.value.let {
        listOf(CallSignal.Microphone(it.isMicrophoneOn), CallSignal.Video(isCameraOn = it.camera != null, isScreenOn = false))
    }

    private suspend fun signal(signals: List<CallSignal>) {
        val key = key ?: return
        if (token != 0L) line.signal(token, peer, key, signals)
    }

    private fun watchVideos(media: CallMedia) = watch(media.videos) { showPeer() }

    private inline fun showPeer(change: () -> Unit = {}) {
        change()
        val sections: Map<String, VideoTrack> = media?.videos?.value.orEmpty()
        val video = when {
            isPeerScreenOn -> sections[SCREEN]
            isPeerCameraOn -> sections[CAMERA]
            else -> null
        }
        update { it.copy(people = listOf(CallPerson(peer.memberId, isMicrophoneOn = isPeerMicrophoneOn, video = video))) }
    }

    override suspend fun hangUp(reason: HangUpReason) = line.hangUp(token, reason, peer.clientId)

    private companion object {
        const val CAMERA = "1"
        const val SCREEN = "2"
    }
}

private fun IceCandidate.toWebRtc() = org.webrtc.IceCandidate(sdpMid, sdpMLineIndex, candidate)
