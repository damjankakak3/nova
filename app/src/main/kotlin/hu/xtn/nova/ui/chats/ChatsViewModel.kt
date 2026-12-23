package hu.xtn.nova.ui.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AccountSession
import hu.xtn.nova.contact.Typist
import hu.xtn.nova.data.ChatSummary
import hu.xtn.nova.protocol.client.ConnectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChatFilter { ALL, UNREAD, DIRECT, GROUPS }

data class ChatsState(
    /** Null until the database has answered. */
    val chats: List<ChatSummary>? = null,
    val archivedCount: Int = 0,
    val typing: Set<Typist> = emptySet(),
    val connection: ConnectionState = ConnectionState.Connecting,
    val selected: Set<Long> = emptySet(),
    val filter: ChatFilter = ChatFilter.ALL,
) {
    val selection: List<ChatSummary> get() = chats.orEmpty().filter { it.chat.id in selected }
}

class ChatsViewModel(session: AccountSession, private val showsArchive: Boolean) : ViewModel() {
    private val service = session.chats
    private val selected = MutableStateFlow(emptySet<Long>())
    private val filter = MutableStateFlow(ChatFilter.ALL)

    val state = combine(
        session.database.chats().observeSummaries(), session.presence.typing, session.client.state, selected, filter,
    ) { summaries, typing, connection, selected, filter ->
        val (archived, current) = summaries.partition { it.chat.isArchived }
        ChatsState((if (showsArchive) archived else current).filter { filter.accepts(it) }, archived.size, typing, connection, selected, filter)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatsState())

    fun show(new: ChatFilter) {
        filter.value = new
    }

    private fun ChatFilter.accepts(summary: ChatSummary) = when (this) {
        ChatFilter.ALL -> true
        ChatFilter.UNREAD -> summary.unreadCount > 0 || summary.chat.isMarkedUnread
        ChatFilter.DIRECT -> !summary.chat.isGroup
        ChatFilter.GROUPS -> summary.chat.isGroup
    }

    fun toggle(chatId: Long) = selected.update { if (chatId in it) it - chatId else it + chatId }
    fun clearSelection() = selected.update { emptySet() }

    fun setPinned(isPinned: Boolean) = forSelection { service.setPinned(it, isPinned) }
    fun setMuted(isMuted: Boolean) = forSelection { service.setMuted(it, if (isMuted) Long.MAX_VALUE else 0) }
    fun setArchived(isArchived: Boolean) = forSelection { service.setArchived(it, isArchived) }
    fun setRead(isRead: Boolean) = forSelection { if (isRead) service.markRead(it) else service.markUnread(it) }
    fun delete() = forSelection { service.deleteChat(it) }

    private fun forSelection(action: suspend (chatId: Long) -> Unit) {
        val chatIds = selected.value
        clearSelection()
        viewModelScope.launch { chatIds.forEach { action(it) } }
    }
}
