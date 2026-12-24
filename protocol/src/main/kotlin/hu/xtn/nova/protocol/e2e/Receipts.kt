package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame

/** The server's answer to every kind of chat message this device sends. Confirm it with [sendReplyAck]. */
class SendReply(val sequence: Long, val token: Long, private val status: Int, private val securityProblem: Boolean) {
    val isAccepted: Boolean get() = status == 1 && token != 0L

    /** The recipient's devices changed; a direct message has to be encrypted again for the current ones, even if accepted. */
    val needsNewKeys: Boolean get() = status in STALE_KEYS || securityProblem

    val outcome: String get() = "status $status" + if (securityProblem) " with a security problem" else ""

    companion object {
        const val TYPE = 74
        private val STALE_KEYS = setOf(8, 9, 10, 12, 13)

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val sequence = u32() and ENCRYPTED_SEQUENCE.inv()
            val token = u64()
            val status = u8()
            val sequenceInGroup = u32OrDefault()
            stringOrDefault()
            SendReply(sequence, token, status, securityProblem = u16OrDefault() == 1 && sequenceInGroup == 0L)
        }
    }
}

fun sendReplyAck(udid: ByteArray, token: Long): Frame = frame(254) { raw(udid).u64(token) }

/** Confirms that an incoming message is stored; until then the server delivers it again. */
fun messageReceivedAck(token: Long, decryptionStatus: Int = 0, decryptionInfo: String = ""): Frame =
    frame(76) {
        u64(token)
        u16(0) // flags
        u16(decryptionStatus)
        u16(0) // client status
        string("")
        string("")
        string(decryptionInfo)
    }
