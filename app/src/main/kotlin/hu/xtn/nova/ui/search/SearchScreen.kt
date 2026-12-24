package hu.xtn.nova.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.data.ChatSummary
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.MessageInChat
import hu.xtn.nova.ui.chats.ChatRow
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.formatListTime
import hu.xtn.nova.ui.components.formatted
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.navigation.SearchRoute
import hu.xtn.nova.ui.people.PersonRow
import hu.xtn.nova.ui.people.SearchField
import hu.xtn.nova.ui.people.matching
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

fun NavGraphBuilder.searchScreen(navController: NavController) {
    composable<SearchRoute> { SearchScreen(it.toRoute<SearchRoute>().chatId, navController) }
}

data class SearchResults(
    val chats: List<ChatSummary> = emptyList(),
    val people: List<Contact> = emptyList(),
    val messages: List<FoundMessage> = emptyList(),
)

data class FoundMessage(val found: MessageInChat, val chatTitle: String)

/** Searches the messages of one chat if [chatId] is given, otherwise everything. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(private val session: AccountSession, private val chatId: Long?) : ViewModel() {
    private val _query = MutableStateFlow("")
    private val database = session.database

    val query = _query.asStateFlow()

    val results = _query.flatMapLatest { query ->
        if (query.isBlank()) flowOf(SearchResults()) else combine(
            database.chats().observeSummaries(), database.contacts().observeKnown(), database.messages().search(likePattern(query)),
        ) { chats, contacts, messages ->
            val titles = chats.associate { it.chat.id to (if (it.chat.isGroup) it.chat.title else it.contact?.displayName.orEmpty()) }
            val found = messages.filter { chatId == null || it.chat.id == chatId }
                .map { FoundMessage(it, titles[it.chat.id].orEmpty()) }
            if (chatId != null) SearchResults(messages = found) else SearchResults(
                chats.filter { titles.getValue(it.chat.id).contains(query.trim(), ignoreCase = true) },
                contacts.matching(query.trim()).filter { contact -> chats.none { it.chat.memberId == contact.memberId } },
                found,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchResults())

    fun setQuery(query: String) {
        _query.value = query
    }

    fun open(memberId: String, onOpened: (chatId: Long) -> Unit) = viewModelScope.launch { onOpened(session.chats.openDirect(memberId)) }

    private fun likePattern(query: String) = "%" + query.trim().replace(Regex("""[\\%_]""")) { "\\" + it.value } + "%"
}

@Composable
private fun SearchScreen(chatId: Long?, navController: NavController) {
    val viewModel = sessionViewModel { SearchViewModel(it, chatId) }
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val open = { id: Long, messageId: Long? -> navController.navigate(ConversationRoute(id, messageId)) }
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(navController::popBackStack)
            SearchField(query, viewModel::setQuery, Modifier.focusRequester(focus))
        }
        LazyColumn {
            items(results.chats, key = { "chat ${it.chat.id}" }) { summary ->
                ChatRow(summary, emptyList(), isSelected = false, onClick = { open(summary.chat.id, null) }, onLongClick = {})
            }
            if (results.people.isNotEmpty()) item { SectionTitle(stringResource(R.string.tab_contacts)) }
            items(results.people, key = { "person ${it.memberId}" }) { contact ->
                PersonRow(contact, Modifier.clickable { viewModel.open(contact.memberId) { open(it, null) } }, contact.phone)
            }
            if (results.messages.isNotEmpty()) item { SectionTitle(stringResource(R.string.messages)) }
            items(results.messages, key = { "message ${it.found.message.id}" }) { result ->
                MessageRow(result, query.trim()) { open(result.found.chat.id, result.found.message.id) }
            }
        }
    }
}

@Composable
private fun MessageRow(result: FoundMessage, query: String, onClick: () -> Unit) {
    val message = result.found.message
    val text = remember(message.text) { formatted(message.text).text }
    val match = text.indexOf(query, ignoreCase = true).coerceAtLeast(0)
    // Long messages are cut so that the match can be seen.
    val start = if (match > 60) text.lastIndexOf(' ', match - 30).coerceAtLeast(0) else 0
    val accent = MaterialTheme.colorScheme.tertiary
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                result.chatTitle.ifEmpty { stringResource(R.string.unknown_person) },
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatListTime(LocalContext.current, message.sentAt),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            buildAnnotatedString {
                if (start > 0) append("…")
                append(text.substring(start))
                val shift = if (start > 0) 1 else 0
                addStyle(SpanStyle(accent, fontWeight = FontWeight.Medium), match - start + shift, (match - start + shift + query.length).coerceAtMost(length))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
