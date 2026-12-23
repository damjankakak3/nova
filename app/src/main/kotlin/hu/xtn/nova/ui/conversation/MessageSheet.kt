package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageStatus
import hu.xtn.nova.protocol.chat.MessageContent

enum class MessageAction(val icon: ImageVector, val label: Int) {
    RETRY(Icons.Rounded.Refresh, R.string.try_again),
    REPLY(Icons.AutoMirrored.Rounded.Reply, R.string.reply),
    COPY(Icons.Rounded.ContentCopy, R.string.copy),
    EDIT(Icons.Rounded.Edit, R.string.edit),
    FORWARD(Icons.AutoMirrored.Rounded.Forward, R.string.forward),
    SHARE(Icons.Rounded.Share, R.string.share),
    INFO(Icons.Rounded.Info, R.string.info),
    SELECT(Icons.Rounded.CheckCircleOutline, R.string.select),
    DELETE(Icons.Rounded.Delete, R.string.delete),
}

private fun Message.actions(canWrite: Boolean, hasFile: Boolean): List<MessageAction> = MessageAction.entries.filter {
    val isSent = token != null && !isDeleted
    when (it) {
        MessageAction.RETRY -> status == MessageStatus.FAILED
        MessageAction.REPLY -> canWrite && isSent && content !is MessageContent.Call
        MessageAction.COPY -> !isDeleted && text.isNotEmpty()
        MessageAction.EDIT -> canWrite && isSent && senderId == null && content is MessageContent.Text
        MessageAction.FORWARD -> !isDeleted && content !is MessageContent.Call && content !is MessageContent.Unsupported
        MessageAction.SHARE -> !isDeleted && hasFile
        MessageAction.INFO -> isSent
        MessageAction.SELECT, MessageAction.DELETE -> true
    }
}

private val QuickReactions = listOf("❤️", "👍", "😂", "😮", "😢", "😡")
private val MoreReactions = (
    "😀 😃 😄 😁 😅 🤣 🙂 😉 😊 😇 🥰 😍 🤩 😘 😋 😜 🤪 🤗 🤭 🤫 🤔 😐 😏 🙄 😬 😌 😴 🤒 🤯 🥳 😎 🤓 😕 😳 🥺 😭 😱 😤 🤬 💀 " +
        "💩 🤡 👻 👀 👎 👌 🤞 🤘 👏 🙌 🙏 💪 🔥 ✨ 🎉 💯 ✅ ❌ 💔 🧡 💛 💚 💙 💜 🖤 🌹 ☕ 🍺 🍕 ⚽"
    ).split(' ')

/** What can be done with the [message] that was long pressed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageSheet(
    message: Message,
    ownReaction: String?,
    canWrite: Boolean,
    hasFile: Boolean,
    onReact: (emoji: String) -> Unit,
    onAction: (MessageAction) -> Unit,
    onDismiss: () -> Unit,
) {
    var showsMore by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            if (canWrite && message.token != null && !message.isDeleted) {
                Reactions(ownReaction, showsMore, onMore = { showsMore = true }) { onDismiss(); onReact(it) }
            }
            if (!showsMore) message.actions(canWrite, hasFile).forEach { action ->
                SheetRow(action.icon, stringResource(action.label)) { onDismiss(); onAction(action) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reactions(own: String?, showsMore: Boolean, onMore: () -> Unit, onReact: (String) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        val quick = if (own == null || own in QuickReactions) QuickReactions else listOf(own) + QuickReactions.dropLast(1)
        (if (showsMore) quick + (MoreReactions - quick.toSet()) else quick).forEach { emoji ->
            Surface(
                onClick = { onReact(emoji) },
                shape = CircleShape,
                color = if (emoji == own) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
            ) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 26.sp) }
            }
        }
        if (!showsMore) {
            Surface(onClick = onMore, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Add, stringResource(R.string.more))
                }
            }
        }
    }
}

/** One line of a sheet: an icon and what it stands for. */
@Composable
fun SheetRow(icon: ImageVector, label: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(label, style = MaterialTheme.typography.bodyLarge)
}
