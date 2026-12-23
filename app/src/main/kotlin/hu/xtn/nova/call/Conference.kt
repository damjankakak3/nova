package hu.xtn.nova.call

import hu.xtn.nova.call.CallPerson.Presence
import hu.xtn.nova.protocol.call.BridgePeer
import hu.xtn.nova.protocol.call.BridgePeer.ConnectionStatus
import hu.xtn.nova.protocol.call.BridgePeer.DisconnectionReason
import hu.xtn.nova.protocol.call.BridgeTrack
import hu.xtn.nova.protocol.call.BridgeUpdate
import hu.xtn.nova.protocol.call.CallPeer

/** Who is in a group call and in which media section each of them sends, as told by the conference bridge. */
class Conference(private val memberId: String) {
    class Person(
        val id: CallPeer,
        val presence: Presence,
        val isMicrophoneOn: Boolean,
        val isSpeaking: Boolean,
        val camera: BridgeTrack?,
        val screen: BridgeTrack?,
    ) {
        val isConnected get() = presence in CONNECTED
        val isExpected get() = isConnected || presence == Presence.INVITED
    }

    private val people = LinkedHashMap<String, Person>()

    /** What each section carries. The bridge says it only once. */
    private val sources = HashMap<String, BridgeTrack.Source>()

    /** Who sends in each section now. The bridge gives those of people who left to others. */
    private val owners = HashMap<String, String>()
    private var hadCompany = false

    /** What the bridge needs of this device's camera; null until it has said so. */
    var sendQuality: BridgeTrack.SendQuality? = null
        private set
    var wasRemoved = false
        private set

    val others: Collection<Person> get() = people.values

    /** Whether everybody left or declined, so that there is nothing to wait for. */
    val isOver: Boolean get() = wasRemoved || hadCompany && others.none { it.isExpected }

    /** The sections to subscribe to. */
    val wantedVideos: Map<CallPeer, List<String>>
        get() = others.filter { it.isConnected }.associate { it.id to listOfNotNull(it.camera?.mid, it.screen?.mid) }.filterValues { it.isNotEmpty() }

    /** The section with the picture of [person], if there is one. A shared screen matters more than a face. */
    fun videoSection(person: Person): String? = listOfNotNull(person.screen, person.camera)
        .firstOrNull { it.state == BridgeTrack.State.ON && owners[it.mid] == person.id.memberId }?.mid

    fun apply(update: BridgeUpdate) {
        for (peer in update.peers) if (peer.id.memberId == memberId) applySelf(peer) else applyOther(peer)
        if (update.isComplete) {
            val present = update.peers.mapTo(HashSet()) { it.id.memberId }
            people.values.removeAll { it.isConnected && it.id.memberId !in present }
        }
        hadCompany = hadCompany || others.any { it.isExpected }
    }

    private fun applySelf(peer: BridgePeer) {
        if (!peer.isConnected && peer.disconnectionReason == DisconnectionReason.CONNECTION_LOST) wasRemoved = true
        sendQuality = peer.tracks.firstOrNull { it.sendQuality != null }?.sendQuality ?: sendQuality
    }

    private fun applyOther(peer: BridgePeer) {
        val presence = presenceOf(peer) ?: return
        if (presence == Presence.LEFT) {
            people -= peer.id.memberId
            return
        }
        for (track in peer.tracks) {
            track.source?.let { sources[track.mid] = it }
            if (peer.isConnected) owners[track.mid] = peer.id.memberId
        }
        val tracks = if (peer.isConnected) peer.tracks.associateBy { sources[it.mid] } else emptyMap()
        people[peer.id.memberId] = Person(
            peer.id, presence,
            isMicrophoneOn = tracks[BridgeTrack.Source.MICROPHONE]?.state == BridgeTrack.State.ON,
            isSpeaking = peer.isSpeaking,
            camera = tracks[BridgeTrack.Source.CAMERA],
            screen = tracks[BridgeTrack.Source.SCREEN],
        )
    }

    /** Null if the report says nothing. */
    private fun presenceOf(peer: BridgePeer): Presence? = if (peer.isConnected) when (peer.connectionStatus) {
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> Presence.CONNECTING
        ConnectionStatus.ON_AIR -> Presence.HERE
        ConnectionStatus.ON_HOLD -> Presence.ON_HOLD
        null -> null
    } else when (peer.disconnectionReason) {
        DisconnectionReason.INVITED -> Presence.INVITED
        DisconnectionReason.BUSY -> Presence.BUSY
        DisconnectionReason.DECLINED -> Presence.DECLINED
        DisconnectionReason.UNAVAILABLE -> Presence.UNREACHABLE
        DisconnectionReason.UNKNOWN, DisconnectionReason.HUNG_UP, DisconnectionReason.CONNECTION_LOST -> Presence.LEFT
        null -> null
    }

    private companion object {
        val CONNECTED = setOf(Presence.CONNECTING, Presence.HERE, Presence.ON_HOLD)
    }
}
