package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.MediaKey
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Leaves out what is null and writes every other default, as the official clients do. */
internal val messageJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
}

/** The JSON that travels with a message ("MsgInfo"): everything the other fields have no place for. */
@Serializable
internal data class MessageInfo(
    val quote: QuotedMessage? = null,
    val edit: EditedMessage? = null,
    @SerialName("1on1reactions") val reaction: DirectReaction? = null,
    val backwardCompatibility: BackwardCompatibility? = null,
    @SerialName("reaction_synced_info") val previousReaction: PreviousReaction? = null,
    @SerialName("generalFwdInfo") val forward: Forward? = null,
    @SerialName("textMetaInfo") val memberMentions: List<TextRange>? = null,
    @SerialName("textMetaInfo_v2") val everyoneMentions: List<TextRange>? = null,
    @SerialName("encryptionRecoveryInfo") val resent: ResentMessage? = null,
    val poll: PollInfo? = null,

    @SerialName("fileInfo") val file: FileInfo? = null,
    val pttVersion: Int? = null,
    @SerialName("audio_ptt") val voice: VoiceInfo? = null,
    @SerialName("ivmInfo") val videoNote: VideoNoteInfo? = null,
    @SerialName("MediaMetadata") val encryption: FileEncryption? = null,
    @SerialName("ThumbnailInfo") val thumbnail: ThumbnailEncryption? = null,

    @SerialName("Type") val type: String? = null,
    @SerialName("URL") val url: String? = null,
    @SerialName("Title") val title: String? = null,
    @SerialName("Text") val text: String? = null,
    @SerialName("ContentType") val contentType: String? = null,
    @SerialName("ContentLength") val contentLength: Long? = null,
    @SerialName("ThumbnailURL") val thumbnailUrl: String? = null,
    @SerialName("ThumbnailContentType") val thumbnailType: String? = null,
    @SerialName("ThumbnailWidth") val thumbnailWidth: Int? = null,
    @SerialName("ThumbnailHeight") val thumbnailHeight: Int? = null,
    @SerialName("ClientInnerMessageType") val source: String? = null,
    @SerialName("custom_sticker_info") val customSticker: CustomSticker? = null,
    @SerialName("pa_message_data") val bot: BotMessage? = null,

    @SerialName("Address") val address: String? = null,

    @SerialName("Name") val name: String? = null,
    @SerialName("SortName") val sortName: String? = null,
    @SerialName("PhoneNumber") val phone: String? = null,
    @SerialName("ViberNumber") val viberPhone: String? = null,
    @SerialName("DownloadId") val avatarId: String? = null,
) {
    fun encode(): String = messageJson.encodeToString(serializer(), this)

    companion object {
        /** Parts that are not as expected count as missing, so that they cannot hide the rest of the message. */
        fun decode(text: String): MessageInfo =
            runCatching { messageJson.decodeFromString(serializer(), text) }.getOrElse { decodeReadableParts(text) }

        private fun decodeReadableParts(text: String): MessageInfo {
            val parts = runCatching { messageJson.parseToJsonElement(text).jsonObject }.getOrElse { return MessageInfo() }
            fun decode(parts: Map<String, JsonElement>) =
                messageJson.decodeFromJsonElement<MessageInfo>(JsonObject(parts))
            return decode(parts.filter { (name, value) -> runCatching { decode(mapOf(name to value)) }.isSuccess })
        }
    }
}

/** Clients write tokens as signed or unsigned numbers, sometimes in quotes. */
internal object TokenSerializer : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("Token", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
    override fun deserialize(decoder: Decoder): Long {
        val written = decoder.decodeString()
        return written.toLongOrNull() ?: written.toULong().toLong()
    }
}

internal typealias Token = @Serializable(with = TokenSerializer::class) Long

@Serializable
internal data class QuotedMessage(
    val token: Token = 0,
    @SerialName("type") val mediaType: Int = 0,
    @SerialName("memberID") val senderId: String = "",
    val text: String = "",
    @SerialName("messageID") val messageId: Int = 0,
    val replySource: Int = 0,
)

@Serializable
internal data class EditedMessage(val token: Token = 0, val messageId: Long = 0, val isSilent: Boolean = false)

/** [oldestCode] is for clients that know only the first five reactions, [emoji] is set for all but the built-in ones. */
@Serializable
internal data class DirectReaction(
    @SerialName("reaction") val oldestCode: Int = ReactionCode.HEART,
    @SerialName("reaction_v1") val code: Int? = null,
    @SerialName("reaction_v2") val emoji: String? = null,
)

@Serializable
internal data class BackwardCompatibility(val features: List<Int>, val flags: Int)

@Serializable
internal data class PreviousReaction(
    @SerialName("prev_reaction_type") val code: Int = 0,
    @SerialName("prev_reaction_text") val emoji: String? = null,
)

@Serializable
internal data class Forward(
    @SerialName("current_forward_info") val label: ForwardLabel = ForwardLabel(),
    @SerialName("num_forwards") val count: Int = 0,
    @SerialName("orig_chat_type") val originalChatType: Int = 0,
)

/** The forwarded label shows only when both are true. */
@Serializable
internal data class ForwardLabel(
    @SerialName("forward_indication_enable") val isEnabled: Boolean = false,
    @SerialName("incoming_message") val wasReceived: Boolean = false,
)

/** Clients use other types for things that are not mentions; those are ignored. */
@Serializable
internal data class TextRange(val end: Int, val memberId: String? = null, val start: Int, val type: Int) {
    companion object {
        const val MEMBER = 0
        const val EVERYONE = 12
    }
}

@Serializable
internal data class ResentMessage(val token: Token, @SerialName("timestamp") val sentAtMs: Long = 0)

/** [mode] 1 is a quiz, which carries its text in [quizText]. */
@Serializable
internal data class PollInfo(
    val type: String = "",
    val tokens: List<Token>? = null,
    @SerialName("multiple") val allowsMultiple: Boolean? = null,
    @SerialName("groupID") val groupId: String = "",
    @SerialName("senderID") val senderId: String = "",
    val mode: Int = 0,
    @SerialName("quiz_text") val quizText: String? = null,
    val options: List<PollInfoOption>? = null,
) {
    companion object {
        const val QUESTION = "poll"
        const val OPTION = "option"
    }
}

@Serializable
internal data class PollInfoOption(
    val name: String = "",
    val token: Token = 0,
    @SerialName("quiz_text") val quizText: String? = null,
)

/** [duration] is in seconds for voice messages and in milliseconds for videos. */
@Serializable
internal data class FileInfo(
    @SerialName("FileName") val name: String = "",
    @SerialName("FileExt") val extension: String = "",
    @SerialName("FileSize") val size: Long = 0,
    @SerialName("OrigSize") val originalSize: Long = 0,
    @SerialName("FileHash") val hash: String = "",
    @SerialName("ContentType") val type: String = "",
    @SerialName("Duration") val duration: Double? = null,
    @SerialName("mediaInfo") val picture: PictureInfo? = null,
)

@Serializable
internal data class PictureInfo(
    @SerialName("MediaType") val type: String = "",
    @SerialName("Width") val width: Int = 0,
    @SerialName("Height") val height: Int = 0,
    @SerialName("isSendImageInHd") val isHd: Boolean? = null,
)

@Serializable
internal data class VoiceInfo(
    @SerialName("duration") val durationMs: Long = 0,
    @SerialName("bars_info") val waveform: String = "",
)

@Serializable
internal data class VideoNoteInfo(val shape: String = "circle")

@Serializable
internal data class FileEncryption(@SerialName("EncParams") val key: MediaKey = MediaKey.NONE)

@Serializable
internal data class ThumbnailEncryption(@SerialName("ThumbnailEP") val key: MediaKey = MediaKey.NONE)

@Serializable
internal data class CustomSticker(
    @SerialName("package_id") val packId: String = "",
    @SerialName("sticker_id") val number: Long = 0,
    val flags: Int = 0,
)

@Serializable
internal data class BotMessage(
    val media: String? = null,
    val text: String? = null,
    val thumbnail: String? = null,
    /** Set to the link if this is only the preview of one, as the official apps send it. */
    @SerialName("alt_text") val alternative: String? = null,
    @SerialName("rich_media") val card: BotCard? = null,
)

@Serializable
internal data class BotCard(@SerialName("Buttons") val items: List<CardItem> = emptyList())

/** One cell of a card made of texts, pictures and links. */
@Serializable
internal data class CardItem(
    @SerialName("Text") val text: String? = null,
    @SerialName("Columns") val columns: Int = 0,
    @SerialName("Rows") val rows: Int = 0,
    @SerialName("ImageUrl") val imageUrl: String? = null,
    @SerialName("ThumbnailUrl") val thumbnailUrl: String? = null,
    @SerialName("Image") val image: String? = null,
    @SerialName("BgMedia") val background: String? = null,
    @SerialName("ActionBody") val link: String? = null,
    @SerialName("Action") val action: CardAction? = null,
) {
    val url: String? get() = webUrl(action?.parameters?.url) ?: webUrl(link)
    val picture: String? get() = webUrl(imageUrl) ?: webUrl(thumbnailUrl) ?: webUrl(image) ?: webUrl(background)

    /** The text is HTML. */
    val lines: List<String> get() = text.orEmpty()
        .replace(LINE_BREAK, "\n").replace(TAG, "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .lines().map(String::trim).filter(String::isNotEmpty)
}

private val LINE_BREAK = Regex("(?i)<br\\s*/?>|</p>|</div>")
private val TAG = Regex("<[^>]*>")

internal fun webUrl(text: String?): String? =
    text?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

/** The cells of a card, which the text of a message holds as a JSON array. Null if it is an ordinary text. */
internal fun cardItems(text: String): List<CardItem>? {
    if (!text.trimStart().startsWith('[')) return null
    val cells = runCatching { messageJson.parseToJsonElement(text).jsonArray }.getOrNull() ?: return null
    return cells.mapNotNull { runCatching { messageJson.decodeFromJsonElement<CardItem>(it) }.getOrNull() }.ifEmpty { null }
}

@Serializable
internal data class CardAction(val parameters: CardActionParameters = CardActionParameters())

@Serializable
internal data class CardActionParameters(val url: String? = null)

/** Hints for the server about what a message belongs to. */
@Serializable
internal data class MediaExtra(
    @SerialName("original_token") val originalToken: Long? = null,
    @SerialName("is_question") val isQuestion: Int? = null,
) {
    fun encode(): String = if (this == MediaExtra()) "" else messageJson.encodeToString(serializer(), this)
}

@Serializable
internal data class MessageExtra(
    @SerialName("reply_identifier") val isReply: Int,
    @SerialName("reply_parent_token") val parentToken: Long? = null,
) {
    fun encode(): String = messageJson.encodeToString(serializer(), this)
}
