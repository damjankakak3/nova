package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.buildBytes
import hu.xtn.nova.protocol.wire.frame

/** Asks [senderId] to send a message again that this device could not decrypt. */
fun resendRequest(senderId: String, token: Long, sequence: Long): Frame = frame(845) {
    u32(sequence)
    string(senderId)
    list(listOf(token)) { bytes(buildBytes { u64(it) }) }
}

/** The server's answer to a [resendRequest]. */
object ResendRequested {
    const val TYPE = 846
}

/**
 * [memberId] could not decrypt these messages of this account. Confirm it with [resendAck], then send them again
 * as [Resent] messages.
 */
class IncomingResendRequest(val memberId: String, val token: Long, val messageTokens: List<Long>) {
    companion object {
        const val TYPE = 847

        fun read(body: ByteArray) = with(ByteReader(body)) {
            IncomingResendRequest(string(), u64(), list(10) { ByteReader(bytes()).u64() })
        }
    }
}

fun resendAck(request: IncomingResendRequest): Frame = frame(848) { u64(request.token) }
