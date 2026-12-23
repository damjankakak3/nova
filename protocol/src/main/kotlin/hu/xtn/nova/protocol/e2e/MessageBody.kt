package hu.xtn.nova.protocol.e2e

import hu.xtn.nova.protocol.chat.WireContent
import hu.xtn.nova.protocol.media.MediaKey
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.buildBytes

/** The encrypted part of direct and group messages. The rest of [WireContent] travels in the clear around it. */
internal object MessageBody {
    fun encode(content: WireContent, sentAtMs: Long): ByteArray = buildBytes {
        string(content.text)
        u64(sentAtMs)
        i32(content.longitude)
        i32(content.latitude)
        u32(content.duration)
        u32(0) // upload duration, only used for statistics
        string(content.info)
        val key = content.mediaKey ?: MediaKey.NONE
        raw(key.key).raw(key.digest).u16(key.flags)
    }

    class Decoded(val content: WireContent, val sentAtMs: Long)

    /** Fills the encrypted fields into [envelope], which holds what was readable without the key. */
    fun decode(plaintext: ByteArray, envelope: WireContent): Decoded = with(ByteReader(plaintext)) {
        val text = string()
        val sentAtMs = u64()
        val longitude = i32()
        val latitude = i32()
        val duration = u32()
        skip(4)
        val info = string()
        val key = MediaKey(raw(16), raw(16), u16OrDefault())
        Decoded(
            envelope.copy(
                text = text, longitude = longitude, latitude = latitude, duration = duration, info = info,
                mediaKey = key.takeIf { it.isEncrypted },
            ),
            sentAtMs,
        )
    }
}
