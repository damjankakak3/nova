package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.SeenBy
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.InfoRow
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.formatDateTime
import java.io.IOException

/** When a message was sent, who has seen it and who reacted to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageInfoSheet(
    message: Message,
    partner: Partner,
    reactions: Map<Long, List<Reaction>>,
    loadSeenBy: suspend (Message) -> List<SeenBy>?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val seenBy by produceState<List<SeenBy>?>(null, message.id) {
        if (partner.chat.isGroup) value = try {
            loadSeenBy(message)
        } catch (_: IOException) {
            null
        }
    }
    ModalBottomSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            InfoRow(stringResource(R.string.status_sent), formatDateTime(context, message.sentAt))
            message.deliveredAt?.let { InfoRow(stringResource(R.string.status_delivered), formatDateTime(context, it)) }
            message.readAt?.let { InfoRow(stringResource(R.string.status_read), formatDateTime(context, it)) }
            message.editedAt?.let { InfoRow(stringResource(R.string.edited).replaceFirstChar(Char::uppercase), formatDateTime(context, it)) }
            seenBy?.takeIf { it.isNotEmpty() }?.let { people ->
                SectionTitle(stringResource(R.string.seen_by))
                people.forEach { PersonRow(partner, it.memberId, formatDateTime(context, it.timeMs)) }
            }
            reactions[message.token]?.let { those ->
                SectionTitle(stringResource(R.string.reactions))
                those.forEach { PersonRow(partner, it.memberId, it.emoji) }
            }
            (message.content as? MessageContent.Poll)?.options?.forEach { option ->
                reactions[option.token]?.let { votes ->
                    SectionTitle(option.text)
                    votes.forEach { PersonRow(partner, it.memberId, "") }
                }
            }
        }
    }
}

/** [memberId] is empty for this account. */
@Composable
private fun PersonRow(partner: Partner, memberId: String, detail: String) {
    val name = if (memberId.isEmpty()) stringResource(R.string.you)
    else partner.nameOf(memberId)?.ifEmpty { null } ?: stringResource(R.string.unknown_person)
    val photoId = if (memberId.isEmpty()) null else partner.members[memberId]?.photoId ?: partner.contact?.photoId
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, photoId?.ifEmpty { null }?.let(::ViberPhoto), size = 36.dp)
        Text(name, Modifier.weight(1f))
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
