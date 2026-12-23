package hu.xtn.nova.ui.chats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R
import hu.xtn.nova.contact.Typist
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.ChatSummary
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.StatusIcon
import hu.xtn.nova.ui.components.formatListTime
import hu.xtn.nova.ui.components.icon
import hu.xtn.nova.ui.components.preview

@Composable
fun ChatSummary.title(): String =
    if (chat.isGroup) chat.title.ifEmpty { stringResource(R.string.group) }
    else contact?.displayName?.ifEmpty { null } ?: stringResource(R.string.unknown_person)

val ChatSummary.photo: ViberPhoto?
    get() = (if (chat.isGroup) chat.iconId else contact?.photoId)?.ifEmpty { null }?.let(::ViberPhoto)

fun Typist.belongsTo(chat: Chat): Boolean = if (chat.isGroup) groupId == chat.groupId else groupId == null && memberId == chat.memberId

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatRow(
    summary: ChatSummary,
    typing: List<Typist>,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val chat = summary.chat
    val isUnread = summary.unreadCount > 0 || chat.isMarkedUnread
    Row(
        modifier
            .fillMaxWidth()
            .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(summary.title(), summary.photo, size = 52.dp, isGroup = chat.isGroup)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    summary.title(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                summary.lastMessage?.let {
                    Text(
                        formatListTime(context, it.sentAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isUnread) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                LastLine(summary, typing.isNotEmpty(), Modifier.weight(1f))
                if (chat.mutedUntil > System.currentTimeMillis()) SmallIcon(Icons.Rounded.NotificationsOff, R.string.muted)
                if (chat.pinnedAt != null) SmallIcon(Icons.Rounded.PushPin, R.string.pinned)
                if (isUnread) UnreadBadge(summary.unreadCount, isMuted = chat.mutedUntil > System.currentTimeMillis())
            }
        }
    }
}

@Composable
private fun LastLine(summary: ChatSummary, isTyping: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val message = summary.lastMessage
    val draft = summary.chat.draft
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val text = when {
            isTyping -> buildAnnotatedString { append(stringResource(R.string.typing)) }
            draft.isNotBlank() -> buildAnnotatedString {
                withStyle(SpanStyle(MaterialTheme.colorScheme.error)) { append(stringResource(R.string.draft) + " ") }
                append(draft)
            }
            message == null -> buildAnnotatedString { }
            else -> {
                if (message.senderId == null && message.content !is MessageContent.Event && message.content !is MessageContent.Call) StatusIcon(message.status, color)
                if (!message.isDeleted) message.content.icon?.let { Icon(it, null, Modifier.size(16.dp), color) }
                val sender = summary.lastSenderName?.takeIf { summary.chat.isGroup && message.content !is MessageContent.Event }
                buildAnnotatedString {
                    if (sender != null) withStyle(SpanStyle(MaterialTheme.colorScheme.onSurface)) { append("${sender.substringBefore(' ')}: ") }
                    append(message.preview(context).replace('\n', ' '))
                }
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isTyping) MaterialTheme.colorScheme.tertiary else color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SmallIcon(icon: ImageVector, label: Int) =
    Icon(icon, stringResource(label), Modifier.size(16.dp), MaterialTheme.colorScheme.outline)

@Composable
private fun UnreadBadge(count: Int, isMuted: Boolean) {
    val color = if (isMuted) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.tertiary
    Box(
        Modifier.defaultMinSize(20.dp, 20.dp).clip(CircleShape).background(color).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (count > 0) {
            Text(
                if (count > 999) "999+" else "$count",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiary,
            )
        }
    }
}
