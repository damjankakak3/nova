package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.acceptedAt
import hu.xtn.nova.protocol.wire.frame

/** The reactions that every Viber client offers, the purple heart first. */
val ViberReactions = listOf("💜", "😄", "😮", "😢", "😡", "👍")

/** The reactions of Viber have a number; every other emoji is sent as text with [EMOJI]. */
internal object ReactionCode {
    const val NONE = 0
    const val HEART = 1
    const val EMOJI = 7

    /** Clients from before the thumbs-up only know the numbers up to this one. */
    const val LAST_OLD = 5

    private val names = listOf("(purple_heart)", "(laugh)", "(oh)", "(sad)", "(angry)", "(like)")

    fun of(emoji: String?): Int = when (emoji) {
        null -> NONE
        in ViberReactions -> ViberReactions.indexOf(emoji) + 1
        else -> EMOJI
    }

    fun emoji(code: Int, text: String?): String? =
        if (code == NONE) null else text?.ifEmpty { null } ?: ViberReactions.getOrElse(code - 1) { ViberReactions.first() }

    /** What clients that know no reactions show instead. */
    fun fallbackText(emoji: String): String = names.getOrElse(of(emoji) - 1) { emoji }
}

/** Sets or, if [emoji] is null, removes this account's reaction to a group message. Answered by [GroupReactionReply]. */
fun groupReaction(
    udid: ByteArray,
    groupId: Long,
    messageToken: Long,
    messageSenderId: String,
    emoji: String?,
    previous: String?,
    sequence: Long,
): Frame = groupReaction(
    udid, groupId, messageToken, messageSenderId, sequence,
    code = ReactionCode.of(emoji),
    previousCode = ReactionCode.of(previous),
    emoji = emoji.takeIf { ReactionCode.of(it) == ReactionCode.EMOJI }.orEmpty(),
    previousEmoji = previous.takeIf { ReactionCode.of(it) == ReactionCode.EMOJI }.orEmpty(),
)

/** Votes for the option of a poll, or takes the vote back. Answered by [GroupReactionReply]. */
fun pollVote(
    udid: ByteArray,
    groupId: Long,
    optionToken: Long,
    pollSenderId: String,
    isChosen: Boolean,
    sequence: Long,
): Frame = groupReaction(
    udid, groupId, optionToken, pollSenderId, sequence,
    code = if (isChosen) ReactionCode.HEART else ReactionCode.NONE,
    previousCode = if (isChosen) ReactionCode.NONE else ReactionCode.HEART,
    mediaType = ClientMediaType.POLL,
)

private fun groupReaction(
    udid: ByteArray,
    groupId: Long,
    messageToken: Long,
    messageSenderId: String,
    sequence: Long,
    code: Int,
    previousCode: Int,
    emoji: String = "",
    previousEmoji: String = "",
    mediaType: Long = 0,
): Frame = frame(335) {
    raw(udid)
    string(messageSenderId)
    u64(messageToken)
    u64(groupId)
    u32(sequence)
    u8(if (code != ReactionCode.NONE) 1 else 0)
    u64(System.currentTimeMillis() / 1000)
    u64(mediaType)
    string("") // statistics
    i32(0) // not a community
    i32(code)
    i32(previousCode)
    string(emoji)
    string(previousEmoji)
}

class GroupReactionReply(val sequence: Long, val isAccepted: Boolean) {
    companion object {
        const val TYPE = 336

        fun read(body: ByteArray) = with(ByteReader(body)) {
            u64() // token of the reaction
            GroupReactionReply(sequence = u32(), isAccepted = u32() == 0L)
        }
    }
}

/** A member reacted to a message, or voted. Confirm it with [groupReactionAck]. */
class IncomingGroupReaction(
    val token: Long,
    val groupId: Long,
    val messageToken: Long,
    val memberId: String,
    /** Made on another device of this account. */
    val isOwn: Boolean,
    /** Null if the reaction was removed. */
    val emoji: String?,
    val timeMs: Long,
) {
    companion object {
        const val TYPE = 337
        private const val OWN = 0x10L

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val groupId = u64()
            val token = u64()
            val messageToken = u64()
            val memberId = string()
            val flags = u32()
            val isSet = u8() != 0
            val timeMs = acceptedAt(token, time())
            u32OrDefault() // kind of action
            val code = u32OrDefault().toInt()
            val previousCode = u32OrDefault().toInt()
            val text = stringOrDefault()
            // Old clients do not tell which reaction they mean.
            val isUnnamed = code == ReactionCode.NONE && previousCode == ReactionCode.NONE
            val emoji = ReactionCode.emoji(if (isUnnamed && isSet) ReactionCode.HEART else code, text)
            IncomingGroupReaction(token, groupId, messageToken, memberId, flags and OWN != 0L, emoji, timeMs)
        }
    }
}

fun groupReactionAck(reaction: IncomingGroupReaction): Frame = frame(338) { u64(reaction.token) }
