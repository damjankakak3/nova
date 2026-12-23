package hu.xtn.nova.protocol.wire

/**
 * One im2 message without its transport envelope.
 *
 * Messages to the server are built by functions that return a [Frame]. Messages from the server are
 * classes with a `TYPE` constant and a `read(body)` function.
 */
class Frame(val type: Int, val body: ByteArray) {
    override fun toString() = "Frame($type, ${body.size} bytes)"
}

inline fun frame(type: Int, write: ByteWriter.() -> Unit = {}): Frame = Frame(type, buildBytes(write))

/** The server refuses larger encrypted messages. */
const val MAX_BODY_SIZE = 0x7800

fun Frame.requireSendable(): Frame = apply {
    require(body.size <= MAX_BODY_SIZE) { "message $type is too large: ${body.size} bytes" }
}
