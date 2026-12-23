package hu.xtn.nova.ui.info

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Message
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.chat.exportChat
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.GroupRole
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.calls.CallButtons
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.ChoiceRow
import hu.xtn.nova.ui.components.ConfirmDialog
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.formatTimer
import hu.xtn.nova.ui.conversation.saveContact
import hu.xtn.nova.ui.conversation.share
import hu.xtn.nova.ui.conversation.start
import hu.xtn.nova.ui.navigation.AddMembersRoute
import hu.xtn.nova.ui.navigation.ChatInfoRoute
import hu.xtn.nova.ui.navigation.ChatsRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.navigation.MediaViewerRoute
import hu.xtn.nova.ui.navigation.SafetyNumberRoute
import hu.xtn.nova.ui.navigation.SearchRoute
import hu.xtn.nova.ui.people.PersonRow
import hu.xtn.nova.ui.rememberSnackbar
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.launch

fun NavGraphBuilder.infoScreens(navController: NavController) {
    composable<ChatInfoRoute> { ChatInfoScreen(it.toRoute<ChatInfoRoute>().chatId, navController) }
    composable<SafetyNumberRoute> { SafetyNumberScreen(it.toRoute<SafetyNumberRoute>().memberId, navController::popBackStack) }
}

private enum class Dialog { NOTE, RENAME, CLEAR, DELETE, LEAVE }

private val Timers = listOf(0, 10, 60, 3_600, 86_400, 7 * 86_400)
private const val HOUR_MS = 3_600_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatInfoScreen(chatId: Long, navController: NavController) {
    val context = LocalContext.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val viewModel = sessionViewModel { ChatInfoViewModel(it, chatId) }
    val state by viewModel.info.collectAsStateWithLifecycle()
    val isBusy by viewModel.requests.isBusy.collectAsStateWithLifecycle()
    val snackbar = viewModel.requests.rememberSnackbar()
    var dialog by remember { mutableStateOf<Dialog?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton(navController::popBackStack) },
                actions = { if (state?.chat?.isMember == true && state?.contact?.isBlocked != true) CallButtons(chatId) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val info = state ?: return@Scaffold
        val chat = info.chat
        val title = if (chat.isGroup) chat.title.ifEmpty { stringResource(R.string.group) }
        else info.contact?.displayName?.ifEmpty { null } ?: stringResource(R.string.unknown_person)
        LazyColumn(contentPadding = padding) {
            item { Header(info, title) }
            item { if (isBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
            item {
                SettingRow(
                    stringResource(R.string.message),
                    Modifier.clickable { navController.navigate(ConversationRoute(chatId)) { popUpTo<ChatsRoute>() } },
                    Icons.AutoMirrored.Outlined.Message,
                )
                SettingRow(stringResource(R.string.search), Modifier.clickable { navController.navigate(SearchRoute(chatId)) }, Icons.Outlined.Search)
                info.contact?.takeIf { it.savedName.isEmpty() && it.phone.isNotEmpty() }?.let { contact ->
                    SettingRow(stringResource(R.string.add_contact), Modifier.clickable { context.saveContact(contact) }, Icons.Outlined.PersonAdd)
                }
                SettingRow(stringResource(R.string.note), Modifier.clickable { dialog = Dialog.NOTE }, Icons.Outlined.EditNote, chat.note)
                MuteRow(chat.mutedUntil, viewModel::setMuted)
                if (chat.isMember && !chat.isCommunity && (!chat.isGroup || info.isAdmin)) {
                    ChoiceRow(
                        stringResource(R.string.disappearing_messages),
                        (Timers + chat.timerSeconds).distinct().sorted(),
                        chat.timerSeconds,
                        { if (it == 0) stringResource(R.string.off) else formatTimer(context, it) },
                        viewModel::setTimer,
                        Icons.Outlined.Timer,
                    )
                }
            }
            if (info.media.isNotEmpty()) item { MediaStrip(info.media) { navController.navigate(MediaViewerRoute(it)) } }
            if (chat.isGroup && chat.isMember) {
                item {
                    SectionTitle(pluralStringResource(R.plurals.members, info.members.size, info.members.size))
                    if (info.isAdmin) {
                        SettingRow(stringResource(R.string.rename_group), Modifier.clickable { dialog = Dialog.RENAME }, Icons.Outlined.Edit)
                        SettingRow(
                            stringResource(R.string.invite_link),
                            Modifier.clickable { viewModel.inviteLink { context.shareText(it) } },
                            Icons.Outlined.Link,
                        )
                        SettingRow(stringResource(R.string.revoke_link), Modifier.clickable(onClick = viewModel::revokeInviteLink), Icons.Outlined.LinkOff)
                    }
                    SettingRow(stringResource(R.string.add_members), Modifier.clickable { navController.navigate(AddMembersRoute(chatId)) }, Icons.Outlined.GroupAdd)
                }
                items(info.members, key = { it.memberId }) { member ->
                    MemberRow(member, info, viewModel) { viewModel.openDirect(member.memberId) { navController.navigate(ConversationRoute(it)) } }
                }
            }
            item {
                SectionTitle(stringResource(R.string.chat))
                info.contact?.let { contact ->
                    SettingRow(
                        stringResource(R.string.safety_number),
                        Modifier.clickable { navController.navigate(SafetyNumberRoute(contact.memberId)) },
                        Icons.Outlined.VerifiedUser,
                    )
                }
                SettingRow(
                    stringResource(R.string.export_chat),
                    Modifier.clickable { scope.launch { context.share(exportChat(context, session.database, chatId, title), "$title.txt") } },
                    Icons.Outlined.FileUpload,
                )
                val red = MaterialTheme.colorScheme.error
                SettingRow(stringResource(R.string.clear_history), Modifier.clickable { dialog = Dialog.CLEAR }, Icons.Outlined.CleaningServices, color = red)
                info.contact?.let { contact ->
                    SettingRow(
                        stringResource(if (contact.isBlocked) R.string.unblock else R.string.block),
                        Modifier.clickable { viewModel.setBlocked(contact.memberId, !contact.isBlocked) },
                        Icons.Outlined.Block,
                        color = red,
                    )
                }
                if (chat.isGroup && chat.isMember) {
                    SettingRow(stringResource(R.string.leave_group), Modifier.clickable { dialog = Dialog.LEAVE }, Icons.AutoMirrored.Outlined.Logout, color = red)
                }
                SettingRow(stringResource(R.string.delete_chat), Modifier.clickable { dialog = Dialog.DELETE }, Icons.Outlined.Delete, color = red)
            }
        }
        val close = { dialog = null }
        when (dialog) {
            null -> Unit
            Dialog.NOTE -> TextDialog(stringResource(R.string.note), chat.note, isRequired = false, viewModel::setNote, close)
            Dialog.RENAME -> TextDialog(stringResource(R.string.group_name), chat.title, isRequired = true, viewModel::rename, close)
            Dialog.CLEAR -> ConfirmDialog(stringResource(R.string.clear_history_question), stringResource(R.string.delete), viewModel::clearHistory, close)
            Dialog.LEAVE -> ConfirmDialog(stringResource(R.string.leave_group_question), stringResource(R.string.leave), viewModel::leave, close)
            Dialog.DELETE -> ConfirmDialog(
                pluralStringResource(R.plurals.delete_chats, 1, 1),
                stringResource(R.string.delete),
                { viewModel.delete(); navController.popBackStack<ChatsRoute>(inclusive = false) },
                close,
            )
        }
    }
}

@Composable
private fun Header(info: ChatInfo, title: String) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val photoId = if (info.chat.isGroup) info.chat.iconId else info.contact?.photoId.orEmpty()
    Avatar(title, photoId.ifEmpty { null }?.let(::ViberPhoto), size = 104.dp, isGroup = info.chat.isGroup)
    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    info.contact?.let { contact ->
        SelectionContainer {
            Text(
                listOf(contact.phone, contact.name.takeIf { it != title }.orEmpty()).filter(String::isNotEmpty).joinToString("  ·  "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MuteRow(mutedUntil: Long, onSet: (until: Long) -> Unit) {
    val now = System.currentTimeMillis()
    val lengths = listOf(0L, HOUR_MS, 8 * HOUR_MS, 7 * 24 * HOUR_MS, Long.MAX_VALUE)
    val current = when {
        mutedUntil <= now -> 0L
        mutedUntil == Long.MAX_VALUE -> Long.MAX_VALUE
        else -> lengths.first { mutedUntil - now <= it }
    }
    val context = LocalContext.current
    ChoiceRow(
        stringResource(R.string.mute),
        lengths,
        current,
        {
            when (it) {
                0L -> stringResource(R.string.off)
                Long.MAX_VALUE -> stringResource(R.string.always)
                else -> formatTimer(context, (it / 1000).toInt())
            }
        },
        { onSet(if (it == 0L || it == Long.MAX_VALUE) it else System.currentTimeMillis() + it) },
        Icons.Outlined.Notifications,
    )
}

@Composable
private fun MediaStrip(media: List<Message>, onOpen: (messageId: Long) -> Unit) {
    val files = LocalSession.current.files
    Column {
        SectionTitle(stringResource(R.string.media))
        LazyRow(Modifier.padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(media, key = { it.id }) { message ->
                Box(
                    Modifier.size(96.dp).clip(MaterialTheme.shapes.extraSmall).clickable { onOpen(message.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    val model: Any? = remember(message.localFile) { files.find(message.localFile) } ?: message.thumbnail
                    AsyncImage(model, null, Modifier.size(96.dp), contentScale = ContentScale.Crop)
                    if (message.type == MessageType.VIDEO) Icon(Icons.Rounded.PlayArrow, null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun MemberRow(member: MemberWithContact, info: ChatInfo, viewModel: ChatInfoViewModel, onMessage: () -> Unit) {
    var isMenuOpen by remember { mutableStateOf(false) }
    val isSelf = member.memberId == viewModel.ownId
    val name = if (isSelf) stringResource(R.string.you) else member.name.orEmpty()
    val role = when (member.role) {
        GroupRole.MEMBER -> ""
        GroupRole.ADMIN -> stringResource(R.string.admin)
        GroupRole.OWNER -> stringResource(R.string.owner)
    }
    Box {
        PersonRow(
            Contact(member.memberId, name = name, photoId = member.photoId.orEmpty()),
            Modifier.clickable(enabled = !isSelf) { isMenuOpen = true },
            role,
        )
        DropdownMenu(isMenuOpen, { isMenuOpen = false }) {
            @Composable
            fun Item(label: Int, onClick: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, { isMenuOpen = false; onClick() })
            Item(R.string.message, onMessage)
            if (info.isAdmin && member.role != GroupRole.OWNER) {
                if (member.role == GroupRole.ADMIN) Item(R.string.remove_admin) { viewModel.setAdmin(member.memberId, false) }
                else Item(R.string.make_admin) { viewModel.setAdmin(member.memberId, true) }
                Item(R.string.remove_from_group) { viewModel.remove(member.memberId) }
            }
        }
    }
}

@Composable
private fun TextDialog(label: String, current: String, isRequired: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = isRequired) },
        confirmButton = {
            TextButton({ onDismiss(); onSave(text) }, enabled = text != current && (text.isNotBlank() || !isRequired)) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun android.content.Context.shareText(text: String) =
    start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
