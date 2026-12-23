package hu.xtn.nova.protocol.call

import hu.xtn.nova.protocol.wire.ByteReader
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One device of a member. The [clientId] is 0 while it is unknown which device will answer. */
@Serializable
data class CallPeer(@SerialName("mid") val memberId: String, @SerialName("cid") val clientId: Int = 0)

/** The server's answer to a request about a call. */
enum class CallStatus {
    OK, FAILED, TIMEOUT, BUSY, DECLINED, UNREACHABLE, FORBIDDEN, NO_SUCH_CALL, ON_ANOTHER_DEVICE
}

/** Why a call ended, in the order of the values on the wire. */
enum class HangUpReason {
    HUNG_UP, PEER_HUNG_UP, ANSWERED_ELSEWHERE, TIMEOUT, ERROR, TRANSFERRED, CANCELLED
}

/** A STUN server, or a TURN server if it has credentials. */
class IceServer(val urls: List<String>, val username: String, val credential: String)

class CallMember(val memberId: String, val name: String, val state: State) {
    /** In the order of the values on the wire. */
    enum class State { INVITED, IN_CALL, HUNG_UP }
}

/** Unknown values become null, so that a newer peer or server cannot break a call. */
internal val callJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = true
}

/** Reads a status whose values 0, 1, 2... mean [meanings] in this message. */
internal fun ByteReader.status(vararg meanings: CallStatus): CallStatus = meanings.getOrElse(i32()) { CallStatus.FAILED }

internal fun ByteReader.hangUpReason(): HangUpReason = HangUpReason.entries.getOrElse(u16()) { HangUpReason.HUNG_UP }

/** A list whose items carry their own length, because they may grow new fields. */
internal inline fun <T> ByteReader.records(read: ByteReader.() -> T): List<T> =
    if (hasMore) list(2) { ByteReader(bytes()).read() } else emptyList()

internal fun ByteReader.iceServers(): List<IceServer> =
    records { IceServer(list(2) { string() }, stringOrDefault(), stringOrDefault()) }

internal fun ByteReader.callMembers(): List<CallMember> = records {
    CallMember(string(), string(), CallMember.State.entries.getOrElse(i32()) { CallMember.State.HUNG_UP })
}

/** A compressed session description; null if the sender left it out. */
internal fun ByteReader.sdp(): String? =
    if (hasMore) bytes().takeIf { it.isNotEmpty() }?.let(::decompressSdp) else null
