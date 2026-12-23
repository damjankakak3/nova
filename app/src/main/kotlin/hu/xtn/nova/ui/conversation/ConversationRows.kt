package hu.xtn.nova.ui.conversation

import hu.xtn.nova.data.MessageItem
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.protocol.chat.MessageContent
import java.time.LocalDate

/** What the list of a conversation shows, one after the other. */
sealed interface ConversationRow {
    val key: Any

    data class Day(val date: LocalDate) : ConversationRow {
        override val key get() = date.toEpochDay().toString()
    }

    data object Unread : ConversationRow {
        override val key get() = "unread"
    }

    data class Bubble(
        val item: MessageItem,
        val reactions: List<Reaction>,
        /** Whether this is the upper or lower end of a run of messages from the same person. */
        val startsRun: Boolean,
        val endsRun: Boolean,
    ) : ConversationRow {
        override val key get() = item.message.id
    }
}

/**
 * Arranges messages, newest first. [unreadAfter] is the token up to which everything had been read when the
 * conversation was opened.
 */
fun buildRows(
    items: List<MessageItem>,
    reactions: Map<Long, List<Reaction>>,
    unreadAfter: Long,
    dateOf: (Long) -> LocalDate,
): List<ConversationRow> = buildList {
    val oldestUnread = items.lastOrNull { it.message.senderId != null && (it.message.token ?: 0) > unreadAfter }
    items.forEachIndexed { index, item ->
        val newer = items.getOrNull(index - 1)
        val older = items.getOrNull(index + 1)
        val date = dateOf(item.message.sentAt)
        val startsDay = older == null || dateOf(older.message.sentAt) != date
        val endsDay = newer != null && dateOf(newer.message.sentAt) != date
        add(
            ConversationRow.Bubble(
                item,
                item.message.token?.let(reactions::get).orEmpty(),
                startsRun = startsDay || item === oldestUnread || !item.belongsWith(older!!),
                endsRun = endsDay || newer == null || newer === oldestUnread || !item.belongsWith(newer),
            ),
        )
        if (item === oldestUnread && unreadAfter > 0) add(ConversationRow.Unread)
        if (startsDay) add(ConversationRow.Day(date))
    }
}

private const val RUN_GAP_MS = 5 * 60_000

private fun MessageItem.belongsWith(other: MessageItem) = message.senderId == other.message.senderId &&
    message.content !is MessageContent.Event && other.message.content !is MessageContent.Event &&
    kotlin.math.abs(message.sentAt - other.message.sentAt) < RUN_GAP_MS
