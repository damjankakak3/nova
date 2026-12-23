package hu.xtn.nova.call

import android.content.Context
import hu.xtn.nova.protocol.call.BridgeMessages
import hu.xtn.nova.protocol.call.BridgeTrack
import hu.xtn.nova.protocol.call.BridgeUpdate
import hu.xtn.nova.protocol.call.CallPeer
import hu.xtn.nova.protocol.call.CallStatus
import hu.xtn.nova.protocol.call.HangUpReason
import kotlinx.coroutines.CoroutineScope

/** A call of a group, in which a server, the conference bridge, passes everybody's media on. */
class GroupCall(
    chatId: Long,
    private val origin: Origin,
    isVideo: Boolean,
    /** The number the server knows this connection by. */
    private val clientId: Int,
    context: Context,
    line: CallLine,
    scope: CoroutineScope,
) : Call(chatId, (origin as? Origin.Ringing)?.token, isVideo, context, line, scope) {
    sealed interface Origin {
        /** Rings [memberIds], the other members of the group. */
        class New(val groupId: Long, val memberIds: List<String>) : Origin
        class Ringing(val token: Long, val callerId: String, val memberIds: List<String>) : Origin

        /** Others have begun it, and it can still be joined. */
        class Running(val token: Long) : Origin
    }

    override val isGroup get() = true
    val callerId: String? get() = (origin as? Origin.Ringing)?.callerId

    private var bridge: BridgeMessages? = null
    private var hasSaidHello = false
    private var conference = Conference(line.memberId)
    private var subscribed = emptyMap<CallPeer, List<String>>()

    override suspend fun begin() = when (origin) {
        is Origin.Ringing -> showInvited(origin.memberIds)
        is Origin.Running -> {
            token = origin.token
            join(isVideo)
        }
        is Origin.New -> {
            showInvited(origin.memberIds)
            val created = line.createGroup(origin.groupId, origin.memberIds, isVideo)
            token = created.token
            if (created.status == CallStatus.OK) join(isVideo) else end(endOf(created.status))
        }
    }

    private fun showInvited(memberIds: List<String>) = update { state ->
        state.copy(people = memberIds.map { CallPerson(it, CallPerson.Presence.INVITED) })
    }

    override suspend fun answerNow(withVideo: Boolean) = join(withVideo)

    private suspend fun join(withVideo: Boolean) {
        val media = openMedia(isConference = true, withVideo)
        media.addConferenceSections()
        watch(media.videos) { showPeople() }
        hasSaidHello = false
        subscribed = emptyMap()
        val offer = media.createOffer()
        var joined = line.joinGroup(token, offer)
        if (joined.status == CallStatus.TIMEOUT) joined = line.joinGroup(token, offer)
        val answer = joined.answer
        if (joined.status != CallStatus.OK || answer == null) return end(endOf(joined.status))
        bridge = BridgeMessages(joined.conferenceId, CallPeer(line.memberId, clientId))
        media.setLocalOffer(joined.changedOffer ?: offer)
        media.setRemoteAnswer(answer)
        conference.sendQuality?.let(media::setSendQuality)
    }

    override suspend fun reconnect() {
        conference = Conference(line.memberId)
        join(withVideo = state.value.camera != null)
    }

    override suspend fun onBridgeMessage(message: String) {
        val media = media ?: return
        val bridge = bridge ?: return
        if (!hasSaidHello) {
            hasSaidHello = true
            media.send(bridge.hello(ownTracks(media), maxVideoHeight = 720))
        }
        val update = BridgeUpdate.read(message) ?: return
        update.offer?.let { media.answer(it) }
        conference.apply(update)
        conference.sendQuality?.let(media::setSendQuality)
        val wanted = conference.wantedVideos
        if (wanted != subscribed) {
            subscribed = wanted
            media.send(bridge.wantVideos(wanted))
        }
        showPeople()
        if (conference.isOver) end(CallEnd.HUNG_UP, HangUpReason.HUNG_UP)
    }

    private fun showPeople() {
        val sections = media?.videos?.value.orEmpty()
        if (conference.others.isEmpty()) return // the bridge has not told yet
        val people = conference.others.map {
            CallPerson(it.id.memberId, it.presence, it.isMicrophoneOn, video = conference.videoSection(it)?.let(sections::get), it.isSpeaking)
        }
        update { it.copy(people = people) }
    }

    fun invite(memberIds: List<String>) = step { line.invite(token, memberIds, isVideo) }

    override suspend fun announceTracks() {
        val media = media ?: return
        if (hasSaidHello) bridge?.let { media.send(it.tracks(ownTracks(media))) }
    }

    private fun ownTracks(media: CallMedia): List<BridgeTrack> {
        val (microphone, camera) = media.ownSections()
        val isMicrophoneOn = state.value.isMicrophoneOn
        return listOfNotNull(
            microphone?.let { BridgeTrack(it, if (isMicrophoneOn) BridgeTrack.State.ON else BridgeTrack.State.MUTED, BridgeTrack.Source.MICROPHONE) },
            camera?.let { BridgeTrack(it, if (media.camera.value != null) BridgeTrack.State.ON else BridgeTrack.State.OFF, BridgeTrack.Source.CAMERA) },
        )
    }

    override suspend fun beforeHangingUp() {
        if (hasSaidHello) bridge?.let { media?.send(it.bye()) }
    }

    override suspend fun hangUp(reason: HangUpReason) = line.hangUp(token, reason)
}
