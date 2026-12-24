package hu.xtn.nova.ui.conversation

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.chat.withoutTracking
import hu.xtn.nova.contact.Typist
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.media.Attachment
import hu.xtn.nova.media.FileTooLarge
import hu.xtn.nova.media.Transfer
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.SeenBy
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.protocol.contact.Presence
import hu.xtn.nova.ui.components.toLocalDate
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Whom the conversation is with. */
data class Partner(
    val chat: Chat,
    val contact: Contact?,
    /** By member id; empty in direct chats. */
    val members: Map<String, MemberWithContact> = emptyMap(),
) {
    /** Whether messages can be sent. */
    val isReachable: Boolean get() = chat.isMember && contact?.isBlocked != true

    fun nameOf(memberId: String): String? = members[memberId]?.name ?: contact?.takeIf { it.memberId == memberId }?.displayName
}

/** What the text field is used for besides a new message. */
sealed interface ComposerMode {
    data object New : ComposerMode
    data class Reply(val message: Message) : ComposerMode
    data class Edit(val message: Message) : ComposerMode
}

data class ConversationState(
    val partner: Partner? = null,
    /** Newest first; null until the database has answered. */
    val rows: List<ConversationRow>? = null,
    /** Reactions by the token of the message, including the votes for poll options. */
    val reactions: Map<Long, List<Reaction>> = emptyMap(),
    val mode: ComposerMode = ComposerMode.New,
    val selected: Set<Long> = emptySet(),
) {
    val selection: List<Message>
        get() = rows.orEmpty().filterIsInstance<ConversationRow.Bubble>().map { it.item.message }.filter { it.id in selected }
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationViewModel(
    context: Context,
    private val session: AccountSession,
    private val chatId: Long,
    private val startAt: Long?,
) : ViewModel() {
    private val service = session.chats
    private val messages = session.database.messages()
    private val limit = MutableStateFlow(PAGE)
    private val mode = MutableStateFlow<ComposerMode>(ComposerMode.New)
    private var draftBeforeEdit = ""
    private val selected = MutableStateFlow(emptySet<Long>())
    private val unreadAfter = MutableStateFlow<Long?>(null)
    private val _jumps = Channel<Long>(Channel.CONFLATED)
    private val _errors = Channel<Int>(Channel.BUFFERED)

    val ownId: String = session.account.memberId
    val text = TextFieldState()
    val player = VoicePlayer(context, viewModelScope)
    val transfers: StateFlow<Map<Long, Transfer>> = session.media.transfers

    /** What this account has sent lately. */
    val recentStickers: Flow<List<MessageContent.Sticker>> =
        messages.observeSentStickers().map { sent -> sent.filterIsInstance<MessageContent.Sticker>().distinct().take(24) }

    /** Messages to scroll to. They are loaded by the time they are emitted here. */
    val jumps: Flow<Long> = _jumps.receiveAsFlow()

    /** String resources of short errors. */
    val errors: Flow<Int> = _errors.receiveAsFlow()

    private val partner: Flow<Partner> = session.database.chats().observe(chatId).filterNotNull().flatMapLatest { chat ->
        if (chat.memberId != null) session.database.contacts().observe(chat.memberId).map { Partner(chat, it) }
        else session.database.contacts().observeMembers(chatId).map { list -> Partner(chat, null, list.associateBy { it.memberId }) }
    }

    /** Whether the messages to this group wait for a member who can hand over its key. */
    val lacksGroupKey: Flow<Boolean> = partner.map { it.chat }.distinctUntilChanged().flatMapLatest { chat ->
        val groupId = chat.groupId
        if (groupId == null || chat.isCommunity) flowOf(false) else session.database.keys().observeGroupKey(groupId).map { it == null }
    }

    private val reactions = messages.observeReactions(chatId).map { list -> list.groupBy { it.messageToken } }

    private val rows = combine(limit.flatMapLatest { messages.observeLatest(chatId, it) }, reactions, unreadAfter.filterNotNull()) {
            items, reactions, unreadAfter ->
        buildRows(items, reactions, unreadAfter, Long::toLocalDate)
    }

    val state: StateFlow<ConversationState> = combine(partner, rows, reactions, mode, selected, ::ConversationState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationState())

    val typing: StateFlow<List<Typist>> = combine(session.presence.typing, partner) { typists, (chat) ->
        typists.filter { if (chat.isGroup) it.groupId == chat.groupId else it.groupId == null && it.memberId == chat.memberId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val presence: StateFlow<Presence?> = partner.map { it.chat.memberId }.distinctUntilChanged()
        .flatMapLatest { memberId -> if (memberId == null) flowOf(null) else session.presence.observe(memberId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            val chat = partner.first().chat
            unreadAfter.value = chat.readToken
            if (chat.draft.isNotEmpty() && text.text.isEmpty()) text.setTextAndPlaceCursorAtEnd(chat.draft)
            val unread = messages.idsReceivedAfter(chatId, chat.readToken)
            (startAt ?: unread.firstOrNull()?.takeIf { unread.size > SCREENFUL })?.let { jumpTo(it) }
            chat.groupId?.let { launch { session.groups.learn(it) } }
            launch { shareTyping(chat) }
            snapshotFlow { text.text.toString() }.drop(1).debounce(500).collectLatest { saveDraft() }
        }
    }

    private suspend fun shareTyping(chat: Chat) {
        var lastSentAt = 0L
        snapshotFlow { text.text.toString() }.drop(1).collectLatest { typed ->
            val now = System.nanoTime() / 1_000_000
            if (typed.isNotEmpty() && now - lastSentAt > TYPING_REPEAT_MS) {
                lastSentAt = now
                session.presence.setTyping(chat, true)
            }
            if (typed.isNotEmpty()) delay(TYPING_REPEAT_MS)
            if (lastSentAt != 0L) session.presence.setTyping(chat, false)
            lastSentAt = 0
        }
    }

    private fun saveDraft() {
        val draft = if (mode.value is ComposerMode.Edit) draftBeforeEdit else text.text.toString()
        act { service.setDraft(chatId, draft) }
    }

    /** Everything up to now has been seen. */
    fun markRead() = act { service.markRead(chatId) }

    /** While the conversation is on the screen, it needs no notifications. */
    fun setVisible(isVisible: Boolean) {
        session.notifications.visibleChatId = if (isVisible) chatId else null
    }

    fun loadOlder() = limit.update { it + PAGE }

    fun jumpToQuoted(token: Long) = act { messages.findByToken(chatId, token)?.let { jumpTo(it.id) } }

    private suspend fun jumpTo(messageId: Long) {
        val needed = messages.countFrom(messageId) + PAGE / 2
        limit.update { maxOf(it, needed) }
        _jumps.send(messageId)
    }

    // Sending

    fun sendText() {
        val typed = withoutTracking(text.text.toString().trim())
        val current = mode.value
        if (typed.isEmpty()) return
        val mentions = findMentions(typed, state.value.partner?.members.orEmpty().values)
        if (current is ComposerMode.Edit) restoreDraft() else text.clearText()
        mode.value = ComposerMode.New
        act {
            if (current is ComposerMode.Edit) service.edit(current.message, typed, mentions)
            else service.sendText(chatId, typed, mentions, (current as? ComposerMode.Reply)?.message)
        }
    }

    /** Sends what the user picked. The [caption] goes with the first one. */
    fun sendPicked(uris: List<Uri>, caption: String = "") = act {
        uris.forEachIndexed { index, uri ->
            sendAttachment { session.preparer.prepare(uri, if (index == 0) withoutTracking(caption) else "") }
        }
    }

    fun sendFiles(uris: List<Uri>) = act {
        uris.forEach { uri -> sendAttachment { session.preparer.prepareFile(uri) } }
    }

    fun sendContent(content: MessageContent) = act { service.send(chatId, content, takeReply()) }

    fun recordVoice(): Flow<List<Int>> {
        player.stop()
        return session.voiceRecorder.record()
    }

    fun discardVoice() = session.voiceRecorder.discard()

    fun sendVoice() {
        val recording = session.voiceRecorder.finish() ?: return
        act { sendAttachment { session.preparer.voice(recording) } }
    }

    private suspend fun sendAttachment(prepare: suspend () -> Attachment) = try {
        service.send(chatId, prepare(), takeReply())
    } catch (_: FileTooLarge) {
        _errors.send(R.string.file_too_large)
    } catch (failure: IOException) {
        Log.w("Nova", "an attachment cannot be read", failure)
        _errors.send(R.string.file_unreadable)
    }

    private fun takeReply(): Message? {
        val reply = mode.value as? ComposerMode.Reply ?: return null
        mode.value = ComposerMode.New
        return reply.message
    }

    // Messages

    fun reply(message: Message) = setMode(ComposerMode.Reply(message))

    fun edit(message: Message) {
        setMode(ComposerMode.New)
        draftBeforeEdit = text.text.toString()
        setMode(ComposerMode.Edit(message))
        text.setTextAndPlaceCursorAtEnd(message.text)
    }

    /** What was being written before the edit began. */
    private fun restoreDraft() {
        text.setTextAndPlaceCursorAtEnd(draftBeforeEdit)
        draftBeforeEdit = ""
    }

    fun setMode(new: ComposerMode) {
        if (mode.value is ComposerMode.Edit) restoreDraft()
        mode.value = new
    }

    fun react(message: Message, emoji: String) = act { service.react(message, emoji) }
    fun vote(message: Message, optionToken: Long) = act { service.vote(message, optionToken) }
    fun retry(message: Message) = act { service.retry(message) }
    fun download(message: Message) = session.media.download(message)
    fun isTransferring(message: Message) = transfers.value[message.id] is Transfer.Running
    fun cancelTransfer(message: Message) = session.media.cancel(message)

    /** Sends copies of [originals], which are downloaded first where necessary. */
    fun forward(originals: List<Message>, chatIds: List<Long>) = act {
        clearSelection()
        for (message in originals) {
            val copy = if (message.content.remoteFile == null || file(message) != null) message else session.media.fetch(message)
            if (copy == null) _errors.send(R.string.file_unreadable) else service.forward(copy, chatIds)
        }
    }

    /** Who has seen a message of a group; null if the server does not tell. */
    suspend fun seenBy(message: Message): List<SeenBy>? = session.groups.seenBy(message)

    /** The chat with the person on a shared contact card, or null if they are not on Viber. */
    suspend fun openContact(card: MessageContent.SharedContact): Long? = session.contacts.lookUp(card.phone)?.let { service.openDirect(it.memberId) }

    fun toggle(messageId: Long) = selected.update { if (messageId in it) it - messageId else it + messageId }
    fun clearSelection() = selected.update { emptySet() }

    fun delete(deleted: List<Message>, forEveryone: Boolean) = act {
        clearSelection()
        if (forEveryone) deleted.forEach { service.deleteForEveryone(it) } else service.deleteForMe(deleted.map { it.id })
    }

    fun block() = act { state.value.partner?.contact?.let { session.contacts.setBlocked(it.memberId, true) } }
    fun unblock() = act { state.value.partner?.contact?.let { session.contacts.setBlocked(it.memberId, false) } }

    fun file(message: Message) = session.files.find(message.localFile)

    /** An address other apps can open the message's file at. */
    fun share(message: Message, displayName: String): Uri? = message.localFile?.let { session.files.share(it, displayName) }

    /** What was started here gets finished even if the conversation is closed. */
    private fun act(action: suspend () -> Unit) = session.launch(action)

    override fun onCleared() {
        player.release()
        session.voiceRecorder.discard()
        saveDraft()
    }

    private companion object {
        const val PAGE = 60

        /** Fewer unread messages than this are visible anyway. */
        const val SCREENFUL = 8
        const val TYPING_REPEAT_MS = 4_000L
    }
}
