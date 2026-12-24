package hu.xtn.nova.ui

import android.net.Uri
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.data.ChatSummary
import hu.xtn.nova.ui.chats.ChatPicker
import hu.xtn.nova.ui.chats.photo
import hu.xtn.nova.ui.chats.title
import hu.xtn.nova.ui.components.Avatar

/** Asks where to send what another app shares, or only whether to send it if the chat is already chosen. */
@Composable
fun ShareSheet(shared: AppIntent.Share, onPicked: (chatIds: List<Long>) -> Unit, onDismiss: () -> Unit) {
    if (shared.chatId == null) return ChatPicker(onPicked, onDismiss)
    val session = LocalSession.current
    val chats by remember { session.database.chats().observeSummaries() }.collectAsStateWithLifecycle(null)
    // The chat may be gone since Android learned about it.
    val chat = (chats ?: return).firstOrNull { it.chat.id == shared.chatId && it.chat.isMember } ?: return ChatPicker(onPicked, onDismiss)
    ShareDialog(shared, chat, onSend = { onDismiss(); onPicked(listOf(chat.chat.id)) }, onDismiss)
}

@Composable
private fun ShareDialog(shared: AppIntent.Share, chat: ChatSummary, onSend: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Avatar(chat.title(), chat.photo, isGroup = chat.chat.isGroup) },
    title = { Text(chat.title(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    text = {
        val picture = shared.files.singleOrNull()?.takeIf { isPicture(it) }
        when {
            picture != null -> AsyncImage(picture, null, Modifier.heightIn(max = 280.dp).clip(MaterialTheme.shapes.medium))
            shared.files.isEmpty() -> Text(shared.text, maxLines = 6, overflow = TextOverflow.Ellipsis)
            else -> Text(pluralStringResource(R.plurals.files, shared.files.size, shared.files.size))
        }
    },
    confirmButton = { TextButton(onSend) { Text(stringResource(R.string.send)) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)

@Composable
private fun isPicture(file: Uri): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(file) { runCatching { resolver.getType(file) }.getOrNull().orEmpty().startsWith("image/") }
}
