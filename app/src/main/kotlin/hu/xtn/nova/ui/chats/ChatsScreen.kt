package hu.xtn.nova.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MarkChatRead
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import hu.xtn.nova.R
import hu.xtn.nova.container
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.ConfirmDialog
import hu.xtn.nova.ui.components.EmptyState
import hu.xtn.nova.ui.components.FilterChips
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.Sheet
import hu.xtn.nova.ui.navigation.ArchivedChatsRoute
import hu.xtn.nova.ui.navigation.ChatsRoute
import hu.xtn.nova.ui.navigation.ConnectionRoute
import hu.xtn.nova.ui.navigation.ContactsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.navigation.LinkRoute
import hu.xtn.nova.ui.navigation.NewGroupRoute
import hu.xtn.nova.ui.navigation.SearchRoute
import hu.xtn.nova.ui.navigation.openTab
import hu.xtn.nova.ui.sessionViewModel
import hu.xtn.nova.ui.settings.StatusDot
import hu.xtn.nova.ui.settings.connectionStatus
import hu.xtn.nova.ui.signin.LinkScreen

fun NavGraphBuilder.chatsScreens(navController: NavController) {
    composable<ChatsRoute> { ChatsScreen(navController, showsArchive = false) }
    composable<ArchivedChatsRoute> { ChatsScreen(navController, showsArchive = true) }
    composable<LinkRoute> { LinkScreen(onBack = { navController.popBackStack() }) }
}

@Composable
private fun ChatsScreen(navController: NavController, showsArchive: Boolean) {
    val viewModel = sessionViewModel { ChatsViewModel(it, showsArchive) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(state.selected.isNotEmpty(), viewModel::clearSelection)
    Scaffold(
        topBar = {
            when {
                state.selected.isNotEmpty() -> SelectionBar(state, viewModel)
                showsArchive -> ArchiveBar(navController::popBackStack)
                else -> ChatsBar(state, navController)
            }
        },
        floatingActionButton = {
            if (!showsArchive) {
                FloatingActionButton({ navController.openTab(ContactsRoute) }) {
                    Icon(Icons.Rounded.Edit, stringResource(R.string.new_message))
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding())) {
            if (!showsArchive) FilterBar(state.filter, viewModel::show)
            ChatList(state, viewModel, PaddingValues(bottom = padding.calculateBottomPadding())) { navController.navigate(ConversationRoute(it)) }
        }
    }
}

@Composable
private fun FilterBar(current: ChatFilter, onSelect: (ChatFilter) -> Unit) =
    FilterChips(ChatFilter.entries, current, { stringResource(it.label) }, onSelect)

private val ChatFilter.label: Int
    get() = when (this) {
        ChatFilter.ALL -> R.string.all
        ChatFilter.UNREAD -> R.string.unread
        ChatFilter.DIRECT -> R.string.direct
        ChatFilter.GROUPS -> R.string.groups
    }

@Composable
private fun ChatList(state: ChatsState, viewModel: ChatsViewModel, padding: PaddingValues, onOpen: (chatId: Long) -> Unit) {
    val chats = state.chats ?: return
    if (chats.isEmpty()) return EmptyState(Icons.Rounded.ChatBubbleOutline, stringResource(R.string.no_chats), Modifier.padding(padding))
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = padding.withRoomForButton()) {
        items(chats, key = { it.chat.id }) { summary ->
            val chatId = summary.chat.id
            ChatRow(
                summary,
                typing = state.typing.filter { it.belongsTo(summary.chat) },
                isSelected = chatId in state.selected,
                onClick = { if (state.selected.isEmpty()) onOpen(chatId) else viewModel.toggle(chatId) },
                onLongClick = { viewModel.toggle(chatId) },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun PaddingValues.withRoomForButton() = PaddingValues(top = calculateTopPadding(), bottom = calculateBottomPadding() + 88.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsBar(state: ChatsState, navController: NavController) {
    var isMenuOpen by remember { mutableStateOf(false) }
    var isReturning by remember { mutableStateOf(false) }
    val context = LocalContext.current
    TopAppBar(
        title = {
            Column(Modifier.clip(MaterialTheme.shapes.small).clickable { navController.navigate(ConnectionRoute) }.padding(end = 12.dp)) {
                Text(stringResource(R.string.app_name))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(state.connection)
                    Text(connectionStatus(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        actions = {
            if (state.connection is ConnectionState.SignedOut) {
                TextButton({ isReturning = true }) { Text(stringResource(R.string.sign_in_again)) }
            }
            IconButton({ navController.navigate(SearchRoute()) }) { Icon(Icons.Rounded.Search, stringResource(R.string.search)) }
            Box {
                IconButton({ isMenuOpen = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(isMenuOpen, { isMenuOpen = false }) {
                    DropdownMenuItem(
                        { Text(stringResource(R.string.new_group)) },
                        { isMenuOpen = false; navController.navigate(NewGroupRoute) },
                    )
                    DropdownMenuItem(
                        { Text(stringResource(R.string.archive) + if (state.archivedCount > 0) " (${state.archivedCount})" else "") },
                        { isMenuOpen = false; navController.navigate(ArchivedChatsRoute) },
                    )
                }
            }
        },
    )
    if (isReturning) {
        SignInAgainSheet({ navController.navigate(LinkRoute) }, context.container::signOut, onDismiss = { isReturning = false })
    }
}

/** The ways back into an account that another phone has taken over. */
@Composable
private fun SignInAgainSheet(onLink: () -> Unit, onSignOut: () -> Unit, onDismiss: () -> Unit) {
    var isSigningOut by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        SettingRow(
            stringResource(R.string.link_with_code), Modifier.clickable { onDismiss(); onLink() },
            Icons.Rounded.QrCode2, stringResource(R.string.link_again_hint),
        )
        SettingRow(
            stringResource(R.string.sign_in_with_number), Modifier.clickable { isSigningOut = true },
            Icons.Rounded.Dialpad, stringResource(R.string.sign_out_warning),
        )
    }
    if (isSigningOut) ConfirmDialog(
        stringResource(R.string.sign_out_question), stringResource(R.string.sign_out), onSignOut, { isSigningOut = false },
        text = stringResource(R.string.sign_out_warning),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveBar(onBack: () -> Unit) =
    TopAppBar(title = { Text(stringResource(R.string.archive)) }, navigationIcon = { BackButton(onBack) })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(state: ChatsState, viewModel: ChatsViewModel) {
    var isDeleting by remember { mutableStateOf(false) }
    val chats = state.selection.map { it.chat }
    val arePinned = chats.all { it.pinnedAt != null }
    val areMuted = chats.all { it.mutedUntil > System.currentTimeMillis() }
    val areArchived = chats.all { it.isArchived }
    val areRead = state.selection.none { it.unreadCount > 0 || it.chat.isMarkedUnread }

    @Composable
    fun Action(icon: ImageVector, label: Int, onClick: () -> Unit) =
        IconButton(onClick) { Icon(icon, stringResource(label)) }

    TopAppBar(
        title = { Text("${state.selected.size}") },
        navigationIcon = { Action(Icons.Rounded.Close, R.string.cancel, viewModel::clearSelection) },
        actions = {
            Action(Icons.Rounded.PushPin, if (arePinned) R.string.unpin else R.string.pin) { viewModel.setPinned(!arePinned) }
            if (areMuted) Action(Icons.Rounded.Notifications, R.string.unmute) { viewModel.setMuted(false) }
            else Action(Icons.Rounded.NotificationsOff, R.string.mute) { viewModel.setMuted(true) }
            if (areRead) Action(Icons.Rounded.MarkChatUnread, R.string.mark_unread) { viewModel.setRead(false) }
            else Action(Icons.Rounded.MarkChatRead, R.string.mark_read) { viewModel.setRead(true) }
            if (areArchived) Action(Icons.Rounded.Unarchive, R.string.unarchive) { viewModel.setArchived(false) }
            else Action(Icons.Rounded.Archive, R.string.to_archive) { viewModel.setArchived(true) }
            Action(Icons.Rounded.Delete, R.string.delete) { isDeleting = true }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    )
    if (isDeleting) {
        ConfirmDialog(
            title = pluralStringResource(R.plurals.delete_chats, chats.size, chats.size),
            confirm = stringResource(R.string.delete),
            onConfirm = viewModel::delete,
            onDismiss = { isDeleting = false },
        )
    }
}
