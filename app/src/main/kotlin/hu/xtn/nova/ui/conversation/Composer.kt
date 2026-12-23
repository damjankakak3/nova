package hu.xtn.nova.ui.conversation

import android.Manifest
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.media.VoiceRecorder
import hu.xtn.nova.ui.components.Avatar
import hu.xtn.nova.ui.components.formatDuration

/** Where messages are written. */
@Composable
fun Composer(state: ConversationState, sendsWithEnter: Boolean, viewModel: ConversationViewModel, onAttach: () -> Unit) {
    var levels by remember { mutableStateOf<List<Int>?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var showsStickers by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(showsStickers) { showsStickers = false }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isRecording = it }
    LaunchedEffect(isRecording) {
        if (isRecording) viewModel.recordVoice().collect { levels = it }
        levels = null
    }
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            val members = state.partner?.members.orEmpty()
            if (members.isNotEmpty()) MentionSuggestions(viewModel.text, members.values, viewModel.ownId)
            ModeBar(state.mode, state.partner, viewModel)
            if (isRecording) {
                RecordingBar(
                    levels.orEmpty(),
                    onDiscard = { viewModel.discardVoice(); isRecording = false },
                    onSend = { viewModel.sendVoice(); isRecording = false },
                )
            } else {
                InputBar(
                    viewModel, state.mode, sendsWithEnter, onAttach, showsStickers,
                    onStickers = { isOn -> showsStickers = isOn; if (isOn) keyboard?.hide() else keyboard?.show() },
                    onRecord = { microphone.launch(Manifest.permission.RECORD_AUDIO) },
                )
                if (showsStickers) {
                    val recent by viewModel.recentStickers.collectAsStateWithLifecycle(null)
                    recent?.let { StickerPanel(it, viewModel::sendContent) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun InputBar(
    viewModel: ConversationViewModel,
    mode: ComposerMode,
    sendsWithEnter: Boolean,
    onAttach: () -> Unit,
    showsStickers: Boolean,
    onStickers: (isOn: Boolean) -> Unit,
    onRecord: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(mode) { if (mode != ComposerMode.New) focus.requestFocus() }
    if (WindowInsets.isImeVisible) LaunchedEffect(Unit) { if (showsStickers) onStickers(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (mode !is ComposerMode.Edit) {
            IconButton(onAttach) { Icon(Icons.Rounded.Add, stringResource(R.string.attach)) }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.weight(1f),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                BasicTextField(
                    viewModel.text,
                    Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(focus)
                        // Pictures and animations from the keyboard or the clipboard.
                        .contentReceiver { content ->
                            if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
                            val pictures = mutableListOf<Uri>()
                            val rest = content.consume { item -> item.uri?.also(pictures::add) != null }
                            viewModel.sendPicked(pictures)
                            rest
                        },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.tertiary),
                    lineLimits = if (sendsWithEnter) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = if (sendsWithEnter) ImeAction.Send else ImeAction.Default,
                    ),
                    onKeyboardAction = { viewModel.sendText() },
                    decorator = { field ->
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                            if (viewModel.text.text.isEmpty()) {
                                Text(stringResource(R.string.message), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            field()
                        }
                    },
                )
                if (mode !is ComposerMode.Edit) IconButton({ onStickers(!showsStickers) }, Modifier.size(48.dp)) {
                    Icon(
                        if (showsStickers) Icons.Outlined.Keyboard else Icons.Outlined.EmojiEmotions,
                        stringResource(if (showsStickers) R.string.keyboard else R.string.stickers),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        when {
            mode is ComposerMode.Edit -> FilledIconButton(viewModel::sendText, Modifier.size(48.dp)) {
                Icon(Icons.Rounded.Check, stringResource(R.string.save))
            }
            viewModel.text.text.isNotBlank() -> FilledIconButton(viewModel::sendText, Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.send))
            }
            else -> IconButton(onRecord, Modifier.size(48.dp)) { Icon(Icons.Rounded.Mic, stringResource(R.string.voice_message)) }
        }
    }
}

/** What is being answered or edited. */
@Composable
private fun ModeBar(mode: ComposerMode, partner: Partner?, viewModel: ConversationViewModel) {
    val message = when (mode) {
        ComposerMode.New -> return
        is ComposerMode.Reply -> mode.message
        is ComposerMode.Edit -> mode.message
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        QuoteContent(
            message.senderId?.let { partner?.nameOf(it).orEmpty() },
            message.content,
            Modifier.weight(1f),
        )
        IconButton({ viewModel.setMode(ComposerMode.New) }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) }
    }
}

@Composable
private fun RecordingBar(levels: List<Int>, onDiscard: () -> Unit, onSend: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(onDiscard, Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
    Waveform(levels.takeLast(48), progress = 1f, Modifier.weight(1f))
    Text(formatDuration(levels.size * VoiceRecorder.LEVEL_INTERVAL_MS), style = MaterialTheme.typography.labelLarge)
    FilledIconButton(onSend, Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.send)) }
}

@Composable
private fun MentionSuggestions(text: TextFieldState, members: Collection<MemberWithContact>, ownId: String) {
    val query = mentionQuery(text.text, text.selection.end) ?: return
    val matches = members.filter { it.memberId != ownId && it.name.orEmpty().contains(query, ignoreCase = true) }
    LazyColumn(Modifier.heightIn(max = 200.dp)) {
        items(matches, key = { it.memberId }) { member ->
            val name = member.name.orEmpty()
            Row(
                Modifier.fillMaxWidth().clickable { text.complete(query, name) }.padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(name, member.photoId?.ifEmpty { null }?.let(::ViberPhoto), size = 32.dp)
                Text(name)
            }
        }
    }
}

private fun TextFieldState.complete(query: String, name: String) = edit {
    val end = selection.end
    replace(end - query.length, end, "$name ")
}
