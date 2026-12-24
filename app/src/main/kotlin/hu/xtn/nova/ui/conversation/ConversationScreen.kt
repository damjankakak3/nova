package hu.xtn.nova.ui.conversation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import hu.xtn.nova.R
import hu.xtn.nova.container
import hu.xtn.nova.data.Message
import hu.xtn.nova.media.Transfer
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.calls.CallButtons
import hu.xtn.nova.ui.calls.RunningCallBar
import hu.xtn.nova.ui.chats.ChatPicker
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.describe
import hu.xtn.nova.ui.components.formatDay
import hu.xtn.nova.ui.components.formatListTime
import hu.xtn.nova.ui.navigation.ChatInfoRoute
import hu.xtn.nova.ui.navigation.ConversationRoute
import hu.xtn.nova.ui.navigation.MediaViewerRoute
import hu.xtn.nova.ui.navigation.VideoNoteRoute
import hu.xtn.nova.ui.sessionViewModel
import hu.xtn.nova.ui.settings.ScaledText
import hu.xtn.nova.ui.settings.connectionStatus
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

fun NavGraphBuilder.conversationScreens(navController: NavController) {
    composable<ConversationRoute> { ConversationScreen(it.toRoute(), navController) }
    composable<MediaViewerRoute> { MediaViewerScreen(it.toRoute<MediaViewerRoute>().messageId, navController::popBackStack) }
    composable<VideoNoteRoute> { VideoNoteScreen(it.toRoute<VideoNoteRoute>().chatId, navController::popBackStack) }
}

/** What is open on top of the conversation. */
private sealed interface Overlay {
    data class Menu(val message: Message) : Overlay
    data class Info(val message: Message) : Overlay
    data class Forward(val messages: List<Message>) : Overlay
    data class Delete(val messages: List<Message>) : Overlay
    data object Attach : Overlay
}

@Composable
private fun ConversationScreen(route: ConversationRoute, navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = LocalSession.current
    val viewModel = sessionViewModel { ConversationViewModel(context.applicationContext, it, route.chatId, route.messageId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val settings by context.container.settings.settings.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val list = rememberLazyListState()
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var highlighted by remember { mutableStateOf<Long?>(null) }

    BackHandler(state.selected.isNotEmpty(), viewModel::clearSelection)
    MarkReadWhileVisible(state, viewModel)
    KeepAtBottom(state, list)
    LaunchedEffect(viewModel) { viewModel.errors.collect { snackbar.showSnackbar(context.getString(it)) } }
    LaunchedEffect(viewModel) {
        viewModel.jumps.collectLatest { messageId ->
            val rows = viewModel.state.first { state -> state.rows?.any { it.key == messageId } == true }.rows!!
            list.scrollToItem(rows.indexOfFirst { it.key == messageId }, scrollOffset = -list.layoutInfo.viewportSize.height / 3)
            highlighted = messageId
            delay(1_500)
            highlighted = null
        }
    }

    val actions = remember(viewModel) {
        object : MessageActions {
            override fun click(message: Message) {
                if (viewModel.state.value.selected.isNotEmpty()) viewModel.toggle(message.id)
                else open(message)
            }

            override fun longClick(message: Message) {
                if (viewModel.state.value.selected.isNotEmpty()) viewModel.toggle(message.id) else overlay = Overlay.Menu(message)
            }

            override fun react(message: Message, emoji: String) {
                if (viewModel.state.value.partner?.isReachable == true) viewModel.react(message, emoji)
            }

            override fun vote(message: Message, optionToken: Long) = viewModel.vote(message, optionToken)
            override fun openQuoted(token: Long) = viewModel.jumpToQuoted(token)

            override fun openProfile(memberId: String) {
                scope.launch { navController.navigate(ChatInfoRoute(session.chats.openDirect(memberId))) }
            }

            private fun open(message: Message) {
                val file = viewModel.file(message)
                val content = message.content
                when {
                    message.isDeleted -> Unit
                    viewModel.isTransferring(message) -> viewModel.cancelTransfer(message)
                    content is MessageContent.Gif && content.url.isNotEmpty() -> navController.navigate(MediaViewerRoute(message.id))
                    content.remoteFile != null && file == null -> viewModel.download(message)
                    content is MessageContent.Voice -> viewModel.player.toggle(message.id, file!!)
                    content is MessageContent.Document ->
                        viewModel.share(message, content.file.name)?.let { if (!context.view(it, content.file.name)) context.share(it, content.file.name) }
                    content is MessageContent.Media || content is MessageContent.Gif -> navController.navigate(MediaViewerRoute(message.id))
                    content is MessageContent.Location -> context.start(
                        Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${content.latitude},${content.longitude}")),
                    )
                    content is MessageContent.SharedContact -> scope.launch {
                        val chatId = runCatching { viewModel.openContact(content) }.getOrNull()
                        if (chatId != null) navController.navigate(ConversationRoute(chatId))
                        else context.start(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", content.phone, null)))
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            if (state.selected.isEmpty()) Column {
                ConversationBar(state.partner, viewModel, navController)
                RunningCallBar(route.chatId)
                StrangerBar(state, viewModel::block)
            } else SelectionBar(state.selection, viewModel, onForward = { overlay = Overlay.Forward(it) }, onDelete = { overlay = Overlay.Delete(it) })
        },
        bottomBar = { BottomArea(state, settings.sendsWithEnter, viewModel) { overlay = Overlay.Attach } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box {
            CompositionLocalProvider(LocalBubbleSpacing provides settings.bubbleSpacing) {
                ScaledText(settings.textSize) { MessageList(state, transfers, list, highlighted, viewModel, actions, padding) }
            }
            ScrollDownButton(list, Modifier.align(Alignment.BottomEnd).padding(padding).padding(12.dp))
        }
    }

    val close = { overlay = null }
    when (val current = overlay) {
        null -> Unit
        Overlay.Attach -> AttachmentSheet(
            isGroup = state.partner?.chat?.isGroup == true,
            onPicked = viewModel::sendPicked,
            onFiles = viewModel::sendFiles,
            onContent = viewModel::sendContent,
            onVideoNote = { navController.navigate(VideoNoteRoute(route.chatId)) },
            onError = { scope.launch { snackbar.showSnackbar(context.getString(it)) } },
            onDismiss = close,
        )
        is Overlay.Menu -> MessageSheet(
            current.message,
            ownReaction = state.reactions[current.message.token]?.firstOrNull { it.memberId.isEmpty() }?.emoji,
            canWrite = state.partner?.isReachable == true,
            hasFile = viewModel.file(current.message) != null,
            onReact = { viewModel.react(current.message, it) },
            onAction = { action ->
                val message = current.message
                when (action) {
                    MessageAction.RETRY -> viewModel.retry(message)
                    MessageAction.REPLY -> viewModel.reply(message)
                    MessageAction.COPY -> context.copy(message.text)
                    MessageAction.EDIT -> viewModel.edit(message)
                    MessageAction.FORWARD -> overlay = Overlay.Forward(listOf(message))
                    MessageAction.SAVE -> scope.launch {
                        val file = viewModel.file(message)
                        val isSaved = CanSaveToPhone && file != null && context.saveToPhone(file, message.content.remoteFile?.name.orEmpty())
                        snackbar.showSnackbar(context.getString(if (isSaved) R.string.saved else R.string.not_saved))
                    }
                    MessageAction.SHARE -> message.content.remoteFile?.let { file ->
                        viewModel.share(message, file.name)?.let { context.share(it, file.name) }
                    }
                    MessageAction.INFO -> overlay = Overlay.Info(message)
                    MessageAction.SELECT -> viewModel.toggle(message.id)
                    MessageAction.DELETE -> overlay = Overlay.Delete(listOf(message))
                }
            },
            onDismiss = close,
        )
        is Overlay.Info -> state.partner?.let { MessageInfoSheet(current.message, it, state.reactions, viewModel::seenBy, close) }
        is Overlay.Forward -> ChatPicker(
            onPicked = { viewModel.forward(current.messages, it) },
            onDismiss = close,
            onlyGroups = current.messages.any { it.content is MessageContent.Poll },
        )
        is Overlay.Delete -> DeleteDialog(current.messages, onDelete = { viewModel.delete(current.messages, it) }, close)
    }
}

/** Offers to save or block someone who is not in the address book, as long as nobody has answered them. */
@Composable
private fun StrangerBar(state: ConversationState, onBlock: () -> Unit) {
    val contact = state.partner?.contact ?: return
    val rows = state.rows ?: return
    val isKnown = contact.savedName.isNotEmpty() || contact.isBlocked || contact.memberId == LocalSession.current.account.memberId
    if (isKnown || rows.isEmpty() || rows.any { it is ConversationRow.Bubble && it.item.message.senderId == null }) return
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        TextButton(onBlock, Modifier.weight(1f)) { Text(stringResource(R.string.block), color = MaterialTheme.colorScheme.error) }
        if (contact.phone.isNotEmpty()) TextButton({ context.saveContact(contact) }, Modifier.weight(1f)) { Text(stringResource(R.string.add_contact)) }
    }
}

@Composable
private fun MarkReadWhileVisible(state: ConversationState, viewModel: ConversationViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val newestIncoming = state.rows.orEmpty().asSequence().filterIsInstance<ConversationRow.Bubble>()
        .firstOrNull { it.item.message.senderId != null }?.item?.message?.id
    LaunchedEffect(newestIncoming, state.partner?.chat?.isMarkedUnread) {
        if (newestIncoming != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.markRead() }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.setVisible(true)
        onPauseOrDispose { viewModel.setVisible(false) }
    }
}

/** Follows new messages if the newest one was visible, and always after sending one. */
@Composable
private fun KeepAtBottom(state: ConversationState, list: LazyListState) {
    val newest = (state.rows?.firstOrNull() as? ConversationRow.Bubble)?.item?.message
    var previous by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(newest?.id) {
        val isNew = previous != null && newest != null && newest.id != previous
        previous = newest?.id
        if (isNew && (newest!!.senderId == null || list.firstVisibleItemIndex <= 2)) list.animateScrollToItem(0)
    }
}

@Composable
private fun MessageList(
    state: ConversationState,
    transfers: Map<Long, Transfer>,
    list: LazyListState,
    highlighted: Long?,
    viewModel: ConversationViewModel,
    actions: MessageActions,
    padding: PaddingValues,
) {
    val rows = state.rows ?: return
    val partner = state.partner ?: return
    val context = LocalContext.current
    val rowCount by rememberUpdatedState(rows.size)
    LaunchedEffect(list) {
        snapshotFlow { rowCount > 0 && (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > rowCount - 15 }
            .distinctUntilChanged().collect { isNearEnd -> if (isNearEnd) viewModel.loadOlder() }
    }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = padding, reverseLayout = true) {
        items(rows, key = { it.key }, contentType = { it::class }) { row ->
            when (row) {
                is ConversationRow.Day -> Notice(formatDay(context, row.date))
                ConversationRow.Unread -> Notice(stringResource(R.string.unread_messages), isAccented = true)
                is ConversationRow.Bubble -> {
                    val message = row.item.message
                    val event = message.content as? MessageContent.Event
                    if (event != null) {
                        val unknown = stringResource(R.string.unknown_person)
                        val actor = message.senderId?.let { row.item.senderName.orEmpty().ifEmpty { unknown } }
                        Notice(event.describe(context, actor) { nameOf(it, partner, viewModel.ownId, context) })
                    } else {
                        val isMarked = message.id in state.selected || message.id == highlighted
                        val background by animateColorAsState(
                            if (isMarked) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f) else Color.Transparent, label = "mark",
                        )
                        val canReply = partner.isReachable && message.isQuotable && state.selected.isEmpty()
                        SwipeToReply(canReply, { viewModel.reply(message) }, Modifier.background(background)) {
                            MessageBubble(row, partner.chat.isGroup, { authorOf(it, partner, viewModel.ownId) }, actions) { footer ->
                                val file = remember(message.id, message.localFile) { viewModel.file(message) }
                                MessageContentView(message, file, transfers[message.id], state.reactions, viewModel.player, actions, footer)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun authorOf(quote: Quote, partner: Partner, ownId: String): String? =
    if (quote.senderId.isEmpty() || quote.senderId == ownId) null
    else partner.nameOf(quote.senderId)?.ifEmpty { null } ?: quote.senderName

private fun nameOf(memberId: String, partner: Partner, ownId: String, context: Context): String =
    if (memberId == ownId) context.getString(R.string.you).lowercase()
    else partner.nameOf(memberId)?.ifEmpty { null } ?: context.getString(R.string.unknown_person)

@Composable
private fun SwipeToReply(isEnabled: Boolean, onReply: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val drag = rememberDraggableState { delta ->
        scope.launch { offset.snapTo((offset.value + delta).coerceIn(0f, threshold * 1.3f)) }
    }
    Box(
        modifier.fillMaxWidth().draggable(
            drag,
            Orientation.Horizontal,
            enabled = isEnabled,
            onDragStopped = {
                if (offset.value >= threshold) onReply()
                offset.animateTo(0f)
            },
        ),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (offset.value > threshold / 3) {
            Icon(
                Icons.AutoMirrored.Rounded.Reply,
                null,
                Modifier.padding(start = 14.dp).size(22.dp),
                if (offset.value >= threshold) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
            )
        }
        Box(Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }) { content() }
    }
}

@Composable
private fun ScrollDownButton(list: LazyListState, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val isScrolledUp by remember { derivedStateOf { list.firstVisibleItemIndex > 4 } }
    if (isScrolledUp) {
        SmallFloatingActionButton({ scope.launch { list.scrollToItem(0) } }, modifier) {
            Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.newest_messages))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationBar(partner: Partner?, viewModel: ConversationViewModel, navController: NavController) {
    val typing by viewModel.typing.collectAsStateWithLifecycle()
    val presence by viewModel.presence.collectAsStateWithLifecycle()
    TopAppBar(
        navigationIcon = { BackButton(navController::popBackStack) },
        title = {
            if (partner != null) {
                val chat = partner.chat
                val title = if (chat.isGroup) chat.title.ifEmpty { stringResource(R.string.group) }
                else partner.contact?.displayName?.ifEmpty { null } ?: stringResource(R.string.unknown_person)
                val photo = (if (chat.isGroup) chat.iconId else partner.contact?.photoId)?.ifEmpty { null }?.let(::ViberPhoto)
                val lastOnline = presence?.lastOnlineMs
                val connection by LocalSession.current.client.state.collectAsStateWithLifecycle()
                val subtitle = when {
                    connection !is ConnectionState.Online -> connectionStatus()
                    typing.isNotEmpty() && chat.isGroup ->
                        typing.mapNotNull { partner.nameOf(it.memberId)?.substringBefore(' ') }.joinToString() + " " + stringResource(R.string.typing)
                    typing.isNotEmpty() -> stringResource(R.string.typing)
                    chat.isGroup -> pluralStringResource(R.plurals.members, partner.members.size, partner.members.size)
                    presence?.isOnline == true -> stringResource(R.string.online)
                    lastOnline != null -> stringResource(R.string.last_online, formatListTime(LocalContext.current, lastOnline))
                    else -> null
                }
                Row(
                    Modifier.fillMaxWidth().clickable { navController.navigate(ChatInfoRoute(chat.id)) }.padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(title, photo, size = 40.dp, isGroup = chat.isGroup)
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (typing.isNotEmpty()) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        actions = { if (partner?.isReachable == true) CallButtons(partner.chat.id) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(
    selection: List<Message>,
    viewModel: ConversationViewModel,
    onForward: (List<Message>) -> Unit,
    onDelete: (List<Message>) -> Unit,
) {
    val context = LocalContext.current
    val oldestFirst = selection.reversed()
    TopAppBar(
        title = { Text("${selection.size}") },
        navigationIcon = { IconButton(viewModel::clearSelection) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) } },
        actions = {
            IconButton({
                context.copy(oldestFirst.map { it.text }.filter(String::isNotEmpty).joinToString("\n"))
                viewModel.clearSelection()
            }) { Icon(Icons.Rounded.ContentCopy, stringResource(R.string.copy)) }
            IconButton({ onForward(oldestFirst) }) { Icon(Icons.AutoMirrored.Rounded.Forward, stringResource(R.string.forward)) }
            IconButton({ onDelete(oldestFirst) }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun BottomArea(state: ConversationState, sendsWithEnter: Boolean, viewModel: ConversationViewModel, onAttach: () -> Unit) {
    val partner = state.partner ?: return
    when {
        partner.isReachable -> Column {
            val lacksKey by viewModel.lacksGroupKey.collectAsStateWithLifecycle(false)
            if (lacksKey) Notice(stringResource(R.string.waiting_for_group_key))
            Composer(state, sendsWithEnter, viewModel, onAttach)
        }
        partner.contact?.isBlocked == true -> TextButton(viewModel::unblock, Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(stringResource(R.string.unblock))
        }
        else -> Text(
            stringResource(R.string.not_a_member),
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DeleteDialog(messages: List<Message>, onDelete: (forEveryone: Boolean) -> Unit, onDismiss: () -> Unit) {
    val canDeleteForEveryone = messages.all { it.senderId == null && it.token != null && !it.isDeleted && it.content !is MessageContent.Call }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.delete_messages, messages.size, messages.size)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (canDeleteForEveryone) {
                    TextButton({ onDismiss(); onDelete(true) }) {
                        Text(stringResource(R.string.delete_for_everyone), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton({ onDismiss(); onDelete(false) }) {
                    Text(stringResource(R.string.delete_for_me), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
