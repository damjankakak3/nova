package hu.xtn.nova.protocol.transport

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.MalformedMessage
import hu.xtn.nova.protocol.wire.buildBytes

/** The header around every im2 message. Client and server write the first two fields in opposite order. */
internal class Envelope(val clientId: Long, val frame: Frame) {
    companion object {
        private const val CLIENT_MARKER = 0x8003fffcL
        private const val SERVER_MARKER_PREFIX = 0x8003L
        private const val TYPE_MASK = 0x7fff

        fun seal(frame: Frame, clientId: Long, counter: Long): ByteArray {
            require(frame.type in 0..TYPE_MASK && frame.body.size <= 0x8000) { "$frame cannot be sent" }
            return buildBytes {
                u32(clientId).u32(CLIENT_MARKER).u16(frame.type).u32(counter).u32(0).raw(frame.body)
            }
        }

        fun open(payload: ByteArray): Envelope {
            val reader = ByteReader(payload)
            if (reader.u32() ushr 16 != SERVER_MARKER_PREFIX) throw MalformedMessage("unknown envelope")
            val clientId = reader.u32()
            val type = reader.u16() and TYPE_MASK
            reader.skip(8) // server counter and flags
            return Envelope(clientId, Frame(type, reader.rest()))
        }
    }
}
