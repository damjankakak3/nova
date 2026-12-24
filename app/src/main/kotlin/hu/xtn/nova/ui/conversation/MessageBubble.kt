package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R
import hu.xtn.nova.data.BubbleSpacing
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import hu.xtn.nova.protocol.chat.ViberReactions
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.StatusIcon
import hu.xtn.nova.ui.components.formatTime
import hu.xtn.nova.ui.components.icon
import hu.xtn.nova.ui.components.preview

/** What can be done with a message in the list. */
interface MessageActions {
    fun click(message: Message)
    fun longClick(message: Message)
    fun react(message: Message, emoji: String)
    fun vote(message: Message, optionToken: Long)
    fun openQuoted(token: Long)
    fun openProfile(memberId: String)
}

/** How close the bubbles of the conversation are, as chosen in the settings. */
val LocalBubbleSpacing = staticCompositionLocalOf { BubbleSpacing.NORMAL }

private val BubbleWidth = 300.dp
private val ReactionsWidth = 84.dp
private val Large = 18.dp
private val Small = 5.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    row: ConversationRow.Bubble,
    isGroup: Boolean,
    /** The name of who wrote the quoted message, or null if it was this account. */
    authorOf: (Quote) -> String?,
    actions: MessageActions,
    content: @Composable (footer: @Composable () -> Unit) -> Unit,
) {
    val message = row.item.message
    val isOwn = message.senderId == null
    val shape = bubbleShape(isOwn, row.startsRun, row.endsRun)
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = LocalBubbleSpacing.current.between.dp * if (row.startsRun) 4 else 1),
        horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        val name = row.item.senderName.orEmpty().ifEmpty { stringResource(R.string.unknown_person) }
        if (isGroup && !isOwn) {
            if (row.endsRun) {
                val photo = row.item.senderPhotoId?.ifEmpty { null }?.let(::ViberPhoto)
                Avatar(name, photo, Modifier.clip(CircleShape).combinedClickable { actions.openProfile(message.senderId!!) }, 32.dp)
            } else {
                Spacer(Modifier.width(32.dp))
            }
            Spacer(Modifier.width(6.dp))
        }
        if (isOwn) ReactionChips(row.reactions, Alignment.End, Modifier.padding(end = 5.dp)) { actions.react(message, it) }
        Surface(
            shape = shape,
            color = bubbleColor(message),
            contentColor = if (isOwn) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
            // The weight makes the bubble narrower where the reactions need the room.
            modifier = Modifier.weight(1f, fill = false).widthIn(max = BubbleWidth).clip(shape)
                .combinedClickable(
                    onLongClick = { actions.longClick(message) },
                    onDoubleClick = { actions.react(message, ViberReactions.first()) }.takeIf { message.token != null && !message.isDeleted },
                ) { actions.click(message) },
        ) {
            Column(Modifier.width(IntrinsicSize.Max)) {
                if (isGroup && !isOwn && row.startsRun && message.hasBubble) SenderName(name)
                if (message.isForwarded && !message.isDeleted) ForwardedLabel()
                message.quote?.takeIf { !message.isDeleted }?.let { QuoteView(it, authorOf(it), actions::openQuoted) }
                content { MessageFooter(message) }
            }
        }
        if (!isOwn) ReactionChips(row.reactions, Alignment.Start, Modifier.padding(start = 5.dp)) { actions.react(message, it) }
    }
}

/** Stickers, video notes and large emoji stand by themselves. */
val Message.hasBubble: Boolean
    get() = isDeleted || quote != null || when (val content = content) {
        is MessageContent.Sticker, is MessageContent.VideoNote -> false
        is MessageContent.Text -> !isShortEmoji(content.text)
        else -> true
    }

@Composable
private fun bubbleColor(message: Message): Color = when {
    !message.hasBubble -> Color.Transparent
    message.senderId == null -> MaterialTheme.colorScheme.tertiaryContainer
    else -> MaterialTheme.colorScheme.surfaceContainerHigh
}

private fun bubbleShape(isOwn: Boolean, startsRun: Boolean, endsRun: Boolean): Shape {
    val top = if (startsRun) Large else Small
    val bottom = if (endsRun) Large else Small
    return if (isOwn) RoundedCornerShape(Large, top, bottom, Large) else RoundedCornerShape(top, Large, Large, bottom)
}

@Composable
private fun SenderName(name: String) = Text(
    name,
    Modifier.padding(start = 12.dp, end = 12.dp, top = 7.dp),
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.tertiary,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun ForwardedLabel() = Row(
    Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(Icons.AutoMirrored.Rounded.Forward, null, Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        stringResource(R.string.forwarded),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QuoteView(quote: Quote, author: String?, onOpen: (token: Long) -> Unit) {
    Surface(
        onClick = { onOpen(quote.token) },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
        modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp).fillMaxWidth(),
    ) {
        QuoteContent(author, quote.content)
    }
}

/** The author and one line of a message that is being answered. [name] is null for this account. */
@Composable
fun QuoteContent(name: String?, content: MessageContent, modifier: Modifier = Modifier) {
    Row(modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.tertiary))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(
                name?.ifEmpty { stringResource(R.string.unknown_person) } ?: stringResource(R.string.you),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                content.icon?.let { Icon(it, null, Modifier.size(14.dp)) }
                Text(
                    content.preview(LocalContext.current).replace('\n', ' '),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The time a message was sent at and how far it has got. */
@Composable
fun MessageFooter(message: Message, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val style = MaterialTheme.typography.labelSmall
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (message.timerSeconds > 0) Icon(Icons.Rounded.Timer, null, Modifier.size(12.dp), color)
        if (message.isRetracted) Text(stringResource(R.string.deleted), style = style, color = MaterialTheme.colorScheme.error)
        if (message.editedAt != null) Text(stringResource(R.string.edited), style = style, color = color)
        Text(formatTime(LocalContext.current, message.sentAt), style = style, color = color)
        if (message.senderId == null && !message.isDeleted && message.content !is MessageContent.Call) StatusIcon(message.status, color, Modifier.size(15.dp))
    }
}

/** The reactions beside a bubble, the most frequent one first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReactionChips(reactions: List<Reaction>, alignment: Alignment.Horizontal, modifier: Modifier, onClick: (emoji: String) -> Unit) {
    if (reactions.isEmpty()) return
    FlowRow(
        modifier.widthIn(max = ReactionsWidth),
        horizontalArrangement = Arrangement.spacedBy(3.dp, alignment),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        reactions.groupBy { it.emoji }.entries.sortedByDescending { it.value.size }.forEach { (emoji, those) ->
            val isOwn = those.any { it.memberId.isEmpty() }
            Text(
                if (those.size > 1) "$emoji ${those.size}" else emoji,
                Modifier.clip(CircleShape)
                    .background(if (isOwn) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onClick(emoji) }
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelLarge,
                color = if (isOwn) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

/** A line between the messages: a day, an event or where the unread ones begin. */
@Composable
fun Notice(text: String, isAccented: Boolean = false) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (isAccented) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
