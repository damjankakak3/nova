package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.FileKind
import hu.xtn.nova.protocol.media.MediaKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a message says, independent of how it is sent. This is also how messages are stored, so a change
 * here must keep old JSON readable: only add fields with defaults.
 */
@Serializable
sealed interface MessageContent {
    @Serializable
    @SerialName("text")
    data class Text(val text: String, val mentions: List<Mention> = emptyList(), val link: LinkPreview? = null) : MessageContent

    @Serializable
    @SerialName("photo")
    data class Photo(override val file: RemoteFile, val caption: String = "", val width: Int = 0, val height: Int = 0) : Media

    @Serializable
    @SerialName("video")
    data class Video(
        override val file: RemoteFile,
        val caption: String = "",
        val durationMs: Long = 0,
        val width: Int = 0,
        val height: Int = 0,
    ) : Media

    /** A short round video recorded in the chat. */
    @Serializable
    @SerialName("video_note")
    data class VideoNote(override val file: RemoteFile, val durationMs: Long = 0) : Media

    /** [waveform] holds bar heights from 0 to 100 and may be empty. */
    @Serializable
    @SerialName("voice")
    data class Voice(override val file: RemoteFile, val durationMs: Long = 0, val waveform: List<Int> = emptyList()) : Media

    @Serializable
    @SerialName("file")
    data class Document(override val file: RemoteFile) : Media

    /** An animation that is either an uploaded [file] or lives at a public [url]. */
    @Serializable
    @SerialName("gif")
    data class Gif(val url: String = "", val file: RemoteFile? = null, val width: Int = 0, val height: Int = 0) : MessageContent

    @Serializable
    @SerialName("sticker")
    data class Sticker(
        val id: Long,
        val packId: Long = 0,
        val customPackId: String = "",
        /** Where the picture of a custom sticker is; the others have a [stickerUrl]. */
        val url: String = "",
    ) : MessageContent

    @Serializable
    @SerialName("location")
    data class Location(val latitude: Double, val longitude: Double, val address: String = "") : MessageContent

    @Serializable
    @SerialName("contact")
    data class SharedContact(val name: String, val phone: String, val memberId: String = "") : MessageContent

    @Serializable
    @SerialName("poll")
    data class Poll(
        val question: String,
        val options: List<PollOption>,
        val allowsMultiple: Boolean = false,
    ) : MessageContent

    /** Something that happened to the chat, shown between the messages. */
    @Serializable
    @SerialName("event")
    data class Event(val kind: EventKind, val memberIds: List<String> = emptyList(), val value: String = "") : MessageContent

    /** A finished or missed call. [durationSeconds] is 0 when nobody answered. */
    @Serializable
    @SerialName("call")
    data class Call(val isVideo: Boolean, val durationSeconds: Long, val isGroup: Boolean = false) : MessageContent

    /** A message of a type this client cannot show; [text] is whatever readable text it carried. */
    @Serializable
    @SerialName("unsupported")
    data class Unsupported(val mediaType: Int, val text: String = "") : MessageContent

    /** Something that could not be decrypted. The real content takes its place if the sender sends it again. */
    @Serializable
    @SerialName("unreadable")
    data object Unreadable : MessageContent

    sealed interface Media : MessageContent {
        val file: RemoteFile
    }
}

/** An uploaded file. Senders know its [objectId]; receivers get a [downloadId] and [bucket]. */
@Serializable
data class RemoteFile(
    val objectId: Long = 0,
    val downloadId: String = "",
    val bucket: String = "",
    val key: MediaKey? = null,
    val name: String = "",
    val size: Long = 0,
    val kind: FileKind = FileKind.DOCUMENT,
    val hash: String = "",
    val thumbnailKey: MediaKey? = null,
) {
    val isUploaded: Boolean get() = objectId != 0L || downloadId.isNotEmpty()
}

val MessageContent.remoteFile: RemoteFile?
    get() = when (this) {
        is MessageContent.Media -> file
        is MessageContent.Gif -> file
        else -> null
    }

fun MessageContent.withFile(file: RemoteFile): MessageContent = when (this) {
    is MessageContent.Photo -> copy(file = file)
    is MessageContent.Video -> copy(file = file)
    is MessageContent.VideoNote -> copy(file = file)
    is MessageContent.Voice -> copy(file = file)
    is MessageContent.Document -> copy(file = file)
    is MessageContent.Gif -> copy(file = file)
    else -> this
}

/** A member mentioned at [start] until [end] of a text. [memberId] is empty when everyone is meant. */
@Serializable
data class Mention(val start: Int, val end: Int, val memberId: String = "")

/**
 * [player] is the address of a player for what the link leads to, if its [site] has one that other apps may show.
 * [ratio] is the shape of the player or picture, or 0 if it is not known.
 */
@Serializable
data class LinkPreview(
    val url: String,
    val title: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val site: String = "",
    val player: String = "",
    val ratio: Float = 0f,
)

/** Votes are reactions to the hidden message that carries the option, so [token] identifies it. */
@Serializable
data class PollOption(val text: String, val token: Long)

@Serializable
enum class EventKind {
    GROUP_CREATED,
    GROUP_RENAMED,
    GROUP_ICON_CHANGED,
    MEMBERS_ADDED,
    MEMBERS_REMOVED,
    MEMBER_LEFT,
    ROLE_CHANGED,

    /** [MessageContent.Event.value] is the new timer in seconds. */
    TIMER_CHANGED,
    SCREENSHOT_TAKEN,
    SAFETY_NUMBER_CHANGED,
}

/** The message a reply refers to, with enough of it to be shown when the original is not available. */
@Serializable
data class Quote(val token: Long, val senderId: String, val senderName: String = "", val content: MessageContent)

/** What a received message does to the chat. */
sealed interface ChatAction {
    data class NewMessage(val content: MessageContent, val quote: Quote? = null, val isForwarded: Boolean = false) : ChatAction
    data class Edit(val token: Long, val text: String, val mentions: List<Mention>) : ChatAction

    /** Sets the sender's reaction in a direct chat; null removes it. Group reactions are separate messages. */
    data class React(val token: Long, val emoji: String?) : ChatAction

    /** An option of a poll that has not been posted yet. It is never shown by itself. */
    data class PollOptionPosted(val text: String) : ChatAction

    /** This device's message could not be read and was sent again. */
    data class Resent(val originalToken: Long, val sentAtMs: Long, val action: ChatAction) : ChatAction
}
