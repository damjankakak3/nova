package hu.xtn.nova.ui.people

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.ui.Requests
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.navigation.ChatsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.rememberSnackbar
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Chooses people for a new group, or for an existing one if [chatId] is given. */
class PickMembersViewModel(private val session: AccountSession, private val chatId: Long?) : ViewModel() {
    private val _picked = MutableStateFlow(emptySet<String>())
    private val _done = Channel<Long>(Channel.CONFLATED)
    private val present = if (chatId == null) flowOf(emptySet())
    else session.database.contacts().observeMembers(chatId).map { members -> members.map { it.memberId }.toSet() }

    val requests = Requests(viewModelScope)
    val picked = _picked.asStateFlow()

    /** The chat of the group once it is created or changed. */
    val done = _done.receiveAsFlow()

    val people = combine(session.database.contacts().observeKnown(), present) { contacts, present ->
        contacts.filter { it.memberId !in present && it.memberId != session.account.memberId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun toggle(memberId: String) = _picked.update { if (memberId in it) it - memberId else it + memberId }

    fun createGroup(name: String) = requests.run { _done.send(session.groups.create(name.trim(), picked.value.toList())) }

    fun addMembers() = requests.run {
        val chat = session.database.chats().find(chatId!!) ?: return@run
        session.groups.addMembers(chat, picked.value.toList())
        _done.send(chat.id)
    }
}

@Composable
fun NewGroupScreen(navController: NavController) {
    val viewModel = sessionViewModel { PickMembersViewModel(it, chatId = null) }
    var name by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(viewModel) {
        viewModel.done.collect { chatId -> navController.navigate(ConversationRoute(chatId)) { popUpTo<ChatsRoute>() } }
    }
    PickMembers(R.string.new_group, viewModel, navController, canFinish = name.isNotBlank(), onFinish = { viewModel.createGroup(name) }) {
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
            label = { Text(stringResource(R.string.group_name)) },
            singleLine = true,
        )
    }
}

@Composable
fun AddMembersScreen(chatId: Long, navController: NavController) {
    val viewModel = sessionViewModel { PickMembersViewModel(it, chatId) }
    LaunchedEffect(viewModel) { viewModel.done.collect { navController.popBackStack() } }
    PickMembers(R.string.add_members, viewModel, navController, canFinish = true, onFinish = viewModel::addMembers) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickMembers(
    title: Int,
    viewModel: PickMembersViewModel,
    navController: NavController,
    canFinish: Boolean,
    onFinish: () -> Unit,
    header: @Composable () -> Unit,
) {
    val people by viewModel.people.collectAsStateWithLifecycle()
    val picked by viewModel.picked.collectAsStateWithLifecycle()
    val isBusy by viewModel.requests.isBusy.collectAsStateWithLifecycle()
    val snackbar = viewModel.requests.rememberSnackbar()
    var query by rememberSaveable { mutableStateOf("") }
    Scaffold(
        Modifier.imePadding(),
        topBar = { TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = { BackButton(navController::popBackStack) }) },
        floatingActionButton = {
            if (canFinish && picked.isNotEmpty()) {
                FloatingActionButton(onFinish) {
                    if (isBusy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Check, stringResource(R.string.done))
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            header()
            SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp))
            PeoplePicker(people.matching(query), picked, viewModel::toggle, Modifier.weight(1f))
        }
    }
}
