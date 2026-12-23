package hu.xtn.nova.protocol.call

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * Builds what this device tells the conference bridge, the server that forwards the media of a group call.
 * The messages go through the data channel of the call. The bridge speaks first; its first message, whatever
 * it is, has to be answered with [hello].
 */
class BridgeMessages(private val conferenceId: String, private val self: CallPeer) {
    private var sequence = 0

    /** The bridge sends no video that is higher than [maxVideoHeight]. */
    fun hello(tracks: List<BridgeTrack>, maxVideoHeight: Int): String =
        message(tracks = tracks, videoConstraints = VideoConstraints(maxVideoHeight), maxForwardedVideoPeers = 6)

    /** To be sent whenever the microphone, the camera or the screen is switched on or off. */
    fun tracks(tracks: List<BridgeTrack>): String = message(tracks = tracks)

    /** Subscribes to these videos and no others: the sections each peer sends its camera and screen in. */
    fun wantVideos(sections: Map<CallPeer, List<String>>): String = message(
        remotePeers = sections.map { (peer, mids) -> WantedPeer(peer, "high", mids.map { WantedTrack(it, "medium") }) },
    )

    /** To be sent before hanging up. */
    fun bye(): String = message(selfState = "disconnected")

    private fun message(
        selfState: String = "connected",
        tracks: List<BridgeTrack>? = null,
        remotePeers: List<WantedPeer>? = null,
        videoConstraints: VideoConstraints? = null,
        maxForwardedVideoPeers: Int? = null,
    ): String {
        val info = PeerInfo(
            "1.0", ++sequence, self, selfState, tracks, remotePeers, videoConstraints, maxForwardedVideoPeers,
        )
        return callJson.encodeToString(
            OutgoingBridgeMessage("EndpointMessage", "Supervisor-$conferenceId", OutgoingPayload("PeerInfoNotification", info)),
        )
    }
}

@Serializable
private class OutgoingBridgeMessage(val colibriClass: String, val to: String, val msgPayload: OutgoingPayload)

@Serializable
private class OutgoingPayload(
    @SerialName("Type") val type: String,
    @SerialName("PeerInfoNotification") val peerInfo: PeerInfo,
)

@Serializable
private class PeerInfo(
    val protocolVersion: String,
    val seq: Int,
    val selfId: CallPeer,
    val selfState: String,
    val tracks: List<BridgeTrack>?,
    val remotePeers: List<WantedPeer>?,
    val videoConstraints: VideoConstraints?,
    val maxForwardedVideoPeers: Int?,
)

@Serializable
private class WantedPeer(val id: CallPeer, val prio: String, val tracks: List<WantedTrack>)

@Serializable
private class WantedTrack(val mid: String, val videoQuality: String)

@Serializable
private class VideoConstraints(val maxHeight: Int)

/** Something a participant sends, in the media section [mid]. */
@Serializable
data class BridgeTrack(
    val mid: String,
    val state: State? = null,
    /** Null if the bridge has named it before. */
    val source: Source? = null,
    /** Only for this device's own camera: what the bridge needs of it at the moment. */
    val sendQuality: SendQuality? = null,
) {
    @Serializable
    enum class State {
        @SerialName("on") ON,
        @SerialName("off") OFF,
        @SerialName("muted") MUTED,
        @SerialName("not_forwarded") NOT_FORWARDED,
    }

    @Serializable
    enum class Source {
        @SerialName("mic") MICROPHONE,
        @SerialName("camera") CAMERA,
        @SerialName("screen") SCREEN,
    }

    @Serializable
    enum class SendQuality {
        @SerialName("off") OFF,
        @SerialName("low") LOW,
        @SerialName("medium") MEDIUM,
        @SerialName("high") HIGH,
    }
}

/** A participant as the bridge sees it. Every report about a peer is complete and replaces the earlier one. */
@Serializable
class BridgePeer(
    @SerialName("peerId") val id: CallPeer,
    private val peerState: String = "connected",
    /** Ignore a connected peer without it. */
    val connectionStatus: ConnectionStatus? = null,
    /** Ignore a disconnected peer without it. */
    val disconnectionReason: DisconnectionReason? = null,
    @SerialName("dominant") val isSpeaking: Boolean = false,
    val tracks: List<BridgeTrack> = emptyList(),
) {
    val isConnected: Boolean get() = peerState != "disconnected"

    @Serializable
    enum class ConnectionStatus {
        @SerialName("connecting") CONNECTING,
        @SerialName("on_air") ON_AIR,
        @SerialName("on_hold") ON_HOLD,
        @SerialName("reconnecting") RECONNECTING,
    }

    @Serializable
    enum class DisconnectionReason {
        @SerialName("unknown") UNKNOWN,

        /** Still ringing. */
        @SerialName("invited") INVITED,
        @SerialName("busy") BUSY,
        @SerialName("declined") DECLINED,
        @SerialName("unavailable") UNAVAILABLE,
        @SerialName("hangup") HUNG_UP,
        @SerialName("connection_lost") CONNECTION_LOST,
    }
}

/** The bridge reports changed participants and, if it changed the media sections, a new offer to answer. */
class BridgeUpdate(
    val offer: String?,
    val peers: List<BridgePeer>,
    /** Peers that are not listed have left. */
    val isComplete: Boolean,
) {
    companion object {
        /** Null for the bridge's other messages, which need no reaction. */
        fun read(json: String): BridgeUpdate? {
            val info = callJson.decodeFromString<IncomingBridgeMessage>(json).msgPayload?.conferenceInfo ?: return null
            return BridgeUpdate(info.compressedSdpOffer?.let(::decodeSdp) ?: info.sdpOffer, info.peers, info.fullUpdate)
        }
    }
}

@Serializable
private class IncomingBridgeMessage(val msgPayload: IncomingPayload? = null)

@Serializable
private class IncomingPayload(@SerialName("ConfInfoNotification") val conferenceInfo: ConferenceInfo? = null)

@Serializable
private class ConferenceInfo(
    val sdpOffer: String? = null,
    val compressedSdpOffer: String? = null,
    val peers: List<BridgePeer> = emptyList(),
    val fullUpdate: Boolean = false,
)
