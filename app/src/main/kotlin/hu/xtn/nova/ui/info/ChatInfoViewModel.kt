package hu.xtn.nova.ui.info

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AccountSession
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.GroupRole
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.protocol.contact.Presence
import hu.xtn.nova.ui.Requests
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ChatInfo(
    val chat: Chat,
    val contact: Contact?,
    val members: List<MemberWithContact>,
    val media: List<Message>,
    val ownRole: GroupRole,
) {
    val isAdmin: Boolean get() = ownRole != GroupRole.MEMBER
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatInfoViewModel(private val session: AccountSession, private val chatId: Long) : ViewModel() {
    private val service = session.chats
    private val database = session.database

    val ownId: String = session.account.memberId
    val requests = Requests(viewModelScope)

    /** Null until the database has answered. */
    val info = combine(
        database.chats().observe(chatId).filterNotNull(),
        database.chats().observe(chatId).map { it?.memberId }
            .flatMapLatest { if (it == null) flowOf(null) else database.contacts().observe(it) },
        database.contacts().observeMembers(chatId),
        database.messages().observeMedia(chatId, listOf(MessageType.PHOTO, MessageType.VIDEO)),
    ) { chat, contact, members, media ->
        ChatInfo(chat, contact, members, media, members.firstOrNull { it.memberId == ownId }?.role ?: GroupRole.MEMBER)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val presence: StateFlow<Presence?> = database.chats().observe(chatId).map { it?.memberId }.distinctUntilChanged()
        .flatMapLatest { if (it == null) flowOf(null) else session.presence.observe(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        requests.run { database.chats().find(chatId)?.groupId?.let { session.groups.refresh(it) } }
    }

    fun setMuted(until: Long) = session.launch { service.setMuted(chatId, until) }
    fun setTimer(seconds: Int) = session.launch { service.setTimer(chatId, seconds) }
    fun setBlocked(memberId: String, isBlocked: Boolean) = session.launch { session.contacts.setBlocked(memberId, isBlocked) }
    fun setNote(note: String) = session.launch { database.chats().setNote(chatId, note.trim()) }
    fun clearHistory() = session.launch { service.clearHistory(chatId) }
    fun delete() = session.launch { service.deleteChat(chatId) }

    fun rename(name: String) = withChat { session.groups.rename(it, name.trim()) }
    fun setAdmin(memberId: String, isAdmin: Boolean) = withChat { session.groups.setAdmin(it, memberId, isAdmin) }
    fun remove(memberId: String) = withChat { session.groups.removeMember(it, memberId) }
    fun leave() = withChat { session.groups.leave(it) }

    fun openDirect(memberId: String, onOpened: (chatId: Long) -> Unit) = requests.run { onOpened(service.openDirect(memberId)) }

    private fun withChat(request: suspend (Chat) -> Unit) = requests.run { database.chats().find(chatId)?.let { request(it) } }
}
