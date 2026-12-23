package hu.xtn.nova.protocol.media

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.buildBytes
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.util.Base64

/** Decrypts one uploaded file; [digest] proves that the downloaded file is the one the sender meant. */
@Serializable(with = MediaKeySerializer::class)
class MediaKey(val key: ByteArray, val digest: ByteArray, val flags: Int = ENCRYPTED) {
    init {
        require(key.size == 16 && digest.size == 16)
    }

    val isEncrypted: Boolean get() = flags and ENCRYPTED != 0

    /** The form used inside message JSON ("EncParams"). */
    fun encode(): String = Base64.getEncoder().encodeToString(buildBytes { i32(flags).raw(key).raw(digest) })

    override fun equals(other: Any?) =
        other is MediaKey && flags == other.flags && key.contentEquals(other.key) && digest.contentEquals(other.digest)

    override fun hashCode() = 31 * key.contentHashCode() + digest.contentHashCode()

    companion object {
        private const val ENCRYPTED = 1
        val NONE = MediaKey(ByteArray(16), ByteArray(16), flags = 0)

        fun decode(encoded: String): MediaKey? = runCatching {
            with(ByteReader(Base64.getDecoder().decode(encoded))) {
                val flags = i32()
                MediaKey(raw(16), raw(16), flags)
            }
        }.getOrNull()?.takeIf { it.isEncrypted }
    }
}

internal object MediaKeySerializer : KSerializer<MediaKey> {
    override val descriptor = PrimitiveSerialDescriptor("MediaKey", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: MediaKey) = encoder.encodeString(value.encode())
    override fun deserialize(decoder: Decoder) = MediaKey.decode(decoder.decodeString()) ?: MediaKey.NONE
}
