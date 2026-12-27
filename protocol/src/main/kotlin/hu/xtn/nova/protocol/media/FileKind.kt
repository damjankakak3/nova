package hu.xtn.nova.protocol.media

import kotlinx.serialization.Serializable

/** The server keeps uploads by the type of the message they belong to. */
@Serializable
enum class FileKind { PHOTO, VIDEO, SPEEX_VOICE, DOCUMENT }

/** Whose picture it is, as the server keeps those of people, groups and communities apart. */
enum class PhotoOwner { PERSON, GROUP, COMMUNITY }
