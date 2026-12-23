package hu.xtn.nova.ui.calls

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.data.ChatSummary
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.ui.chats.photo
import hu.xtn.nova.ui.chats.title
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.EmptyState
import hu.xtn.nova.ui.components.FilterChips
import hu.xtn.nova.ui.components.formatDuration
import hu.xtn.nova.ui.components.formatListTime
import hu.xtn.nova.ui.navigation.CallsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

fun NavGraphBuilder.callsScreen(navController: NavController) {
    composable<CallsRoute> { CallsScreen { navController.navigate(ConversationRoute(it)) } }
}

data class PastCall(val message: Message, val summary: ChatSummary) {
    val content: MessageContent.Call get() = message.content as MessageContent.Call
    val isMissed: Boolean get() = message.senderId != null && content.durationSeconds == 0L
}

class CallsViewModel(session: AccountSession) : ViewModel() {
    /** Newest first; null until the database has answered. */
    val calls = combine(
        session.database.messages().observeByType(listOf(MessageType.CALL), limit = 300), session.database.chats().observeSummaries(),
    ) { messages, chats ->
        val byId = chats.associateBy { it.chat.id }
        messages.mapNotNull { found -> byId[found.chat.id]?.let { PastCall(found.message, it) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CallsScreen(onOpen: (chatId: Long) -> Unit) {
    val viewModel = sessionViewModel { CallsViewModel(it) }
    val all by viewModel.calls.collectAsStateWithLifecycle()
    var showsMissed by rememberSaveable { mutableStateOf(false) }
    val calls = if (showsMissed) all?.filter { it.isMissed } else all
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_calls)) }) }) { padding ->
        Column(Modifier.padding(padding)) {
            FilterChips(listOf(false, true), showsMissed, { stringResource(if (it) R.string.missed else R.string.all) }) { showsMissed = it }
            when {
                calls == null -> Unit
                calls.isEmpty() -> EmptyState(Icons.Outlined.Call, stringResource(R.string.no_calls))
                else -> LazyColumn {
                    items(calls, key = { it.message.id }) { call -> CallRow(call) { onOpen(call.summary.chat.id) } }
                }
            }
        }
    }
}

@Composable
private fun CallRow(call: PastCall, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = if (call.isMissed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Avatar(call.summary.title(), call.summary.photo, size = 48.dp, isGroup = call.summary.chat.isGroup)
    Column(Modifier.weight(1f)) {
        Text(call.summary.title(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val (icon, label) = when {
                call.isMissed -> Icons.AutoMirrored.Rounded.CallMissed to R.string.missed_call
                call.message.senderId == null -> Icons.AutoMirrored.Rounded.CallMade to R.string.outgoing_call
                else -> Icons.AutoMirrored.Rounded.CallReceived to R.string.incoming_call
            }
            Icon(icon, stringResource(label), Modifier.size(16.dp), color)
            val duration = call.content.durationSeconds.takeIf { it > 0 }?.let { "  ·  " + formatDuration(it * 1000) }.orEmpty()
            Text(formatListTime(LocalContext.current, call.message.sentAt) + duration, style = MaterialTheme.typography.bodyMedium, color = color)
        }
    }
    val context = LocalContext.current
    IconButton({ CallActivity.dial(context, call.summary.chat.id, call.content.isVideo) }) {
        Icon(
            if (call.content.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Call,
            stringResource(if (call.content.isVideo) R.string.video_call else R.string.voice_call),
        )
    }
}
