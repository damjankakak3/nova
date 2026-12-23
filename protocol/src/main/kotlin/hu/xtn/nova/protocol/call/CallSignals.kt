package hu.xtn.nova.protocol.call

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** What the two ends of a one-to-one call tell each other through the server. */
sealed interface CallSignal {
    /** Has to come first in the answer to a call. */
    data object Capabilities : CallSignal
    data class Offer(val sdp: String) : CallSignal
    data class Answer(val sdp: String) : CallSignal
    data class Candidates(val candidates: List<IceCandidate>) : CallSignal
    data class Microphone(val isOn: Boolean) : CallSignal

    /** Whether the camera and the screen are being sent; null leaves one as it was. */
    data class Video(val isCameraOn: Boolean? = null, val isScreenOn: Boolean? = null) : CallSignal

    /** Asks the other end to send its [Microphone] and [Video] state. */
    data object TrackStateRequest : CallSignal
}

@Serializable
data class IceCandidate(val candidate: String, val sdpMid: String = "0", val sdpMLineIndex: Int = 0)

private const val VERSION = 5
private const val PHONE = 1
private val CAPABILITIES = listOf("sdp_base64")

@Serializable
private class WireSignals(val messages: List<WireSignal> = emptyList())

/** Every kind of signal; [type] tells which of the other fields it has. */
@Serializable
private class WireSignal(
    val type: String,
    val version: Int? = null,
    val deviceType: Int? = null,
    val capabilities: List<String>? = null,
    val sdpType: String? = null,
    val sdpFormat: String? = null,
    val sdp: String? = null,
    val iceCandidates: List<IceCandidate>? = null,
    val tracks: List<WireTrack>? = null,
)

@Serializable
private class WireTrack(val source: String = "camera", val state: String = "")

internal fun encodeSignals(signals: List<CallSignal>): String =
    callJson.encodeToString(WireSignals(signals.map { it.toWire() }))

/** Kinds this app does not know are left out. */
internal fun decodeSignals(json: String): List<CallSignal> =
    callJson.decodeFromString<WireSignals>(json).messages.mapNotNull { it.toSignal() }

private fun CallSignal.toWire(): WireSignal = when (this) {
    CallSignal.Capabilities ->
        WireSignal("capabilities", version = VERSION, deviceType = PHONE, capabilities = CAPABILITIES)
    is CallSignal.Offer -> WireSignal("sdp", sdpType = "offer", sdpFormat = "base64", sdp = encodeSdp(sdp))
    is CallSignal.Answer -> WireSignal("sdp", sdpType = "answer", sdpFormat = "base64", sdp = encodeSdp(sdp))
    is CallSignal.Candidates -> WireSignal("ice", iceCandidates = candidates)
    is CallSignal.Microphone ->
        WireSignal("audio_tracks_updated", tracks = listOf(WireTrack("mic", if (isOn) "on" else "muted")))
    is CallSignal.Video -> WireSignal(
        "video_tracks_updated",
        tracks = listOfNotNull(
            isCameraOn?.let { WireTrack("camera", if (it) "on" else "off") },
            isScreenOn?.let { WireTrack("screen", if (it) "on" else "off") },
        ),
    )
    CallSignal.TrackStateRequest -> WireSignal("request_media_tracks")
}

private fun WireSignal.toSignal(): CallSignal? = when (type) {
    "capabilities" -> CallSignal.Capabilities
    "sdp" -> when (sdpType) {
        "offer" -> CallSignal.Offer(decodeSdp(sdp.orEmpty()))
        "answer" -> CallSignal.Answer(decodeSdp(sdp.orEmpty()))
        else -> null
    }
    "ice" -> CallSignal.Candidates(iceCandidates.orEmpty())
    "audio_tracks_updated" -> CallSignal.Microphone(tracks.orEmpty().any { it.state == "on" })
    "video_tracks_updated" -> CallSignal.Video(isOn("camera"), isOn("screen"))
    "request_media_tracks" -> CallSignal.TrackStateRequest
    else -> null
}

private fun WireSignal.isOn(source: String): Boolean? = tracks?.find { it.source == source }?.let { it.state == "on" }

@Serializable
private class OfferDescription(
    val version: Int,
    val deviceType: Int,
    val transceiversInfo: List<Transceiver>,
    val capabilities: List<String>,
)

@Serializable
private class Transceiver(val mid: String, val source: String)

/** Tells which media section of an offer carries what. Voice calls have all three sections as well. */
internal val offerDescription: String = callJson.encodeToString(
    OfferDescription(
        VERSION,
        PHONE,
        listOf(Transceiver("0", "mic"), Transceiver("1", "camera"), Transceiver("2", "screen")),
        CAPABILITIES,
    ),
)
