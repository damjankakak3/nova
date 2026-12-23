package hu.xtn.nova.protocol.media

import kotlinx.serialization.Serializable

/** The server keeps uploads by the type of the message they belong to. */
@Serializable
enum class FileKind { PHOTO, VIDEO, SPEEX_VOICE, DOCUMENT }
