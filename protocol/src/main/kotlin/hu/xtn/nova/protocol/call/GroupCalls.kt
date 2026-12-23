package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

private const val NO_ATTACHMENT = "{}"

/** Rings [memberIds], the other members of the group. The answer is a [GroupCallCreated]; then join the call. */
fun createGroupCall(sequence: Long, groupId: Long, memberIds: List<String>, isVideo: Boolean): Frame = frame(700) {
    u32(sequence)
    list(memberIds) { string(it) }
    string(NO_ATTACHMENT)
    i32(0) // not continued from a one-to-one call
    i32(if (isVideo) 1 else 0)
    string(callJson.encodeToString(CallOrigin(groupId.toString())))
    i32(0) // any relay region
}

/** Tells the members a call rings for which group it belongs to. */
@Serializable
private class CallOrigin(val groupId: String? = null)

internal fun groupIdOf(callOrigin: String): Long? =
    if (callOrigin.isEmpty()) null else callJson.decodeFromString<CallOrigin>(callOrigin).groupId?.toLongOrNull()

class GroupCallCreated(
    val sequence: Long,
    val status: CallStatus,
    val token: Long,
    val conferenceId: String,
    val unreachableMemberIds: List<String>,
) {
    companion object {
        const val TYPE = 701

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val status = status(
                CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT, CallStatus.FAILED, CallStatus.UNREACHABLE,
                CallStatus.OK, // for some members only, see unreachableMemberIds
                CallStatus.FORBIDDEN,
            )
            val sequence = u32()
            val token = u64()
            val conferenceId = string()
            string() // attachment
            val unreachable = unreachableMembers()
            // Without a token there is no call, so none of the members could be reached.
            GroupCallCreated(
                sequence,
                if (status == CallStatus.OK && token == 0L) CallStatus.UNREACHABLE else status,
                token, conferenceId, unreachable,
            )
        }
    }
}

/** Reads a status per member, of which 0 is success. */
private fun ByteReader.unreachableMembers(): List<String> =
    list(6) { string() to i32() }.filter { (_, status) -> status != 0 }.map { (memberId, _) -> memberId }

/** Joins a call this device created, that rings, or that is known to be running. The answer is a [GroupCallJoined]. */
fun joinGroupCall(sequence: Long, token: Long, offer: String): Frame = frame(702) {
    u64(token)
    bytes(compressSdp(offer))
    string(NO_ATTACHMENT)
    i32(1) // unified plan
    u32(sequence)
    i32(0) // not through a link
}

class GroupCallJoined(
    val sequence: Long,
    val status: CallStatus,
    val token: Long,
    val conferenceId: String,
    val answer: String?,
    /** The offer as the server changed it. If there is one, it has to be the local description. */
    val changedOffer: String?,
) {
    companion object {
        const val TYPE = 703

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val status = status(
                CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT, CallStatus.NO_SUCH_CALL, CallStatus.FORBIDDEN,
                CallStatus.ON_ANOTHER_DEVICE,
            )
            val token = u64()
            val answer = sdp()
            val changedOffer = changedOffer(string())
            val conferenceId = string()
            GroupCallJoined(sequence = u32(), status, token, conferenceId, answer, changedOffer)
        }

        private fun changedOffer(attachment: String): String? {
            if (attachment.isEmpty()) return null
            val changed = callJson.decodeFromString<JoinAttachment>(attachment)
            return changed.localDescCompressed?.let(::decodeSdp) ?: changed.localDesc?.ifEmpty { null }
        }
    }
}

@Serializable
private class JoinAttachment(val localDesc: String? = null, val localDescCompressed: String? = null)

/** Rings more members, or the same ones again. The answer is a [GroupCallInviteReply]. */
fun inviteToGroupCall(sequence: Long, token: Long, memberIds: List<String>, isVideo: Boolean): Frame = frame(707) {
    u64(token)
    list(memberIds) { string(it) }
    string(NO_ATTACHMENT)
    u32(sequence)
    i32(if (isVideo) 1 else 0)
}

class GroupCallInviteReply(val sequence: Long, val status: CallStatus, val unreachableMemberIds: List<String>) {
    companion object {
        const val TYPE = 708

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(8) // token
            val status = status(
                CallStatus.OK, CallStatus.FAILED, CallStatus.TIMEOUT, CallStatus.NO_SUCH_CALL, CallStatus.FORBIDDEN,
            )
            string() // attachment
            val unreachable = unreachableMembers()
            GroupCallInviteReply(sequence = u32(), status, unreachable)
        }
    }
}

/** Who is in a call this device has not joined. Confirm it with [groupCallUpdateAck]. */
class GroupCallUpdate(val messageToken: Long, val token: Long, val members: List<CallMember>) {
    companion object {
        const val TYPE = 860

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val messageToken = u64()
            val token = u64()
            skip(4) // voice or video
            GroupCallUpdate(messageToken, token, callMembers())
        }
    }
}

fun groupCallUpdateAck(update: GroupCallUpdate): Frame = frame(861) { u64(update.messageToken).u64(update.token) }

/** Asks whether group calls are still running. The answer is a [GroupCallStatuses]. */
fun groupCallStatusQuery(sequence: Long, tokens: List<Long>): Frame = frame(822) {
    u32(sequence)
    list(tokens) { token -> u16(9).u8(0).u64(token) } // 0 is a group call
}

class GroupCallStatus(
    val token: Long,
    val isRunning: Boolean,
    /** Null if the server does not tell. */
    val members: List<CallMember>?,
)

/** Empty if the server could not answer. */
class GroupCallStatuses(val sequence: Long, val calls: List<GroupCallStatus>) {
    companion object {
        const val TYPE = 823
        private const val OK = 1

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val status = i32()
            val sequence = u32()
            GroupCallStatuses(sequence, if (status == OK) records { callStatus() } else emptyList())
        }

        private fun ByteReader.callStatus(): GroupCallStatus {
            val token = u64()
            val isRunning = u8() != 0
            string() // origin
            u32OrDefault() // voice or video
            return GroupCallStatus(token, isRunning, if (hasMore) callMembers() else null)
        }
    }
}
