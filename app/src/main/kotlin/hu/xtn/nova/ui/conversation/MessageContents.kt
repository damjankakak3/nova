package hu.xtn.nova.ui.conversation

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.Reaction
import hu.xtn.nova.media.Transfer
import hu.xtn.nova.protocol.chat.LinkPreview
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.protocol.chat.stickerUrl
import hu.xtn.nova.ui.components.formatDuration
import hu.xtn.nova.ui.components.formatSpeed
import java.io.File
import kotlin.math.roundToInt

/** Shows what a message contains. [footer] is its time and status. */
@Composable
fun MessageContentView(
    message: Message,
    file: File?,
    transfer: Transfer?,
    reactions: Map<Long, List<Reaction>>,
    player: VoicePlayer,
    actions: MessageActions,
    footer: @Composable () -> Unit,
) {
    if (message.isDeleted) return DeletedText(footer)
    when (val content = message.content) {
        is MessageContent.Text ->
            if (message.hasBubble) TextContent(content, onLongClick = { actions.longClick(message) }, footer) else Standalone(footer) { Text(content.text, fontSize = 44.sp, lineHeight = 52.sp) }
        is MessageContent.Photo -> Picture(message, file, transfer, content.width, content.height, content.caption, footer)
        is MessageContent.Video ->
            Picture(message, file, transfer, content.width, content.height, content.caption, footer, content.durationMs)
        is MessageContent.Gif -> Picture(message, file ?: content.url.ifEmpty { null }, transfer, content.width, content.height, "", footer)
        is MessageContent.VideoNote -> Standalone(footer) {
            Box(Modifier.size(200.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                Thumbnail(message, file)
                MediaOverlay(message, file != null, transfer, content.durationMs)
            }
        }
        is MessageContent.Sticker -> Standalone(footer) { AsyncImage(stickerUrl(content), stringResource(R.string.sticker), Modifier.size(150.dp)) }
        is MessageContent.Voice -> VoiceContent(message, content, file, transfer, player, footer)
        is MessageContent.Document -> DocumentContent(content, file != null, transfer, footer)
        is MessageContent.Location -> IconContent(
            Icons.Outlined.Place,
            content.address.ifEmpty { stringResource(R.string.location) },
            "%.5f, %.5f".format(content.latitude, content.longitude),
            footer,
        )
        is MessageContent.SharedContact -> IconContent(null, content.name.ifEmpty { content.phone }, content.phone, footer)
        is MessageContent.Poll -> PollContent(message, content, reactions, actions, footer)
        is MessageContent.Call -> CallContent(message, content, footer)
        is MessageContent.Unsupported -> MissingContent(content.text, R.string.unsupported_message, footer)
        MessageContent.Unreadable -> MissingContent("", R.string.unreadable_message, footer)
        is MessageContent.Event -> Unit // shown as a notice
    }
}

@Composable
private fun DeletedText(footer: @Composable () -> Unit) = Row(
    Modifier.padding(horizontal = 12.dp, vertical = LocalBubbleSpacing.current.inside.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.Bottom,
) {
    Text(stringResource(R.string.deleted_message), color = MaterialTheme.colorScheme.onSurfaceVariant, fontStyle = FontStyle.Italic)
    footer()
}

@Composable
private fun Standalone(footer: @Composable () -> Unit, content: @Composable () -> Unit) =
    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.End) {
        content()
        footer()
    }

@Composable
private fun TextContent(content: MessageContent.Text, onLongClick: () -> Unit, footer: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        content.link?.takeIf { it.title.isNotEmpty() || it.imageUrl.isNotEmpty() }?.let { LinkCard(it, onLongClick) }
        MessageText(content.text, content.mentions, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = LocalBubbleSpacing.current.inside.dp), footer)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LinkCard(link: LinkPreview, onLongClick: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Column(
        Modifier.padding(6.dp).fillMaxWidth().clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .combinedClickable(onLongClick = onLongClick) { runCatching { uriHandler.openUri(link.url) } },
    ) {
        if (link.imageUrl.isNotEmpty()) {
            AsyncImage(link.imageUrl, null, Modifier.fillMaxWidth().height(140.dp), contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            if (link.title.isNotEmpty()) {
                Text(link.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                link.url.substringAfter("://").substringBefore('/'),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/** A photo, video or animation, as large as it is going to be even before it is there. */
@Composable
private fun Picture(
    message: Message,
    model: Any?,
    transfer: Transfer?,
    width: Int,
    height: Int,
    caption: String,
    footer: @Composable () -> Unit,
    durationMs: Long? = null,
) {
    val ratio = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.6f, 1.9f) else 1f
    Column {
        Box(Modifier.width(if (ratio < 1f) 230.dp else 300.dp).aspectRatio(ratio), contentAlignment = Alignment.Center) {
            Thumbnail(message, model)
            MediaOverlay(message, model != null, transfer, durationMs)
            if (caption.isEmpty()) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 7.dp, vertical = 2.dp),
                ) { MessageFooter(message, Color.White) }
            }
        }
        if (caption.isNotEmpty()) {
            MessageText(caption, emptyList(), Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = LocalBubbleSpacing.current.inside.dp), footer)
        }
    }
}

/** The small picture that came with a message, covered by the real one once that is there. */
@Composable
private fun Thumbnail(message: Message, model: Any?) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        message.thumbnail?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (model != null) AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun MediaOverlay(message: Message, isHere: Boolean, transfer: Transfer?, durationMs: Long?) {
    when {
        transfer is Transfer.Running -> RunningTransfer(transfer)
        !isHere -> OverlayCircle { Icon(Icons.Rounded.Download, stringResource(R.string.download), tint = Color.White) }
        durationMs != null -> OverlayCircle { Icon(Icons.Rounded.PlayArrow, stringResource(R.string.play), Modifier.size(30.dp), Color.White) }
    }
    if (durationMs != null || !isHere) {
        val size = message.content.remoteFile?.size ?: 0
        val label = listOfNotNull(
            durationMs?.takeIf { it > 0 }?.let(::formatDuration),
            size.takeIf { !isHere && it > 0 }?.let { Formatter.formatShortFileSize(LocalContext.current, it) },
        ).joinToString("  ")
        if (label.isNotEmpty()) {
            Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.TopStart) { OverlayLabel(label) }
        }
    }
}

/** The ring fills while a file is on its way. Compressing comes before that, so it only spins and tells how far it is in words. */
@Composable
private fun RunningTransfer(transfer: Transfer.Running) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OverlayCircle { ProgressRing(if (transfer.isCompressing) 0f else transfer.progress, Color.White) }
        if (transfer.isCompressing) OverlayLabel(stringResource(R.string.compressing, (transfer.progress * 100).roundToInt()))
    }

@Composable
private fun OverlayLabel(text: String) = Text(
    text,
    Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 7.dp, vertical = 2.dp),
    style = MaterialTheme.typography.labelSmall,
    color = Color.White,
)

@Composable
private fun OverlayCircle(content: @Composable () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), Alignment.Center) { content() }

@Composable
private fun ProgressRing(progress: Float, color: Color) = Box(contentAlignment = Alignment.Center) {
    if (progress > 0f) CircularProgressIndicator({ progress }, Modifier.size(30.dp), color, strokeWidth = 3.dp, trackColor = Color.Transparent)
    else CircularProgressIndicator(Modifier.size(30.dp), color, strokeWidth = 3.dp)
    Icon(Icons.Rounded.Close, stringResource(R.string.cancel), Modifier.size(16.dp), color)
}

@Composable
private fun VoiceContent(
    message: Message,
    content: MessageContent.Voice,
    file: File?,
    transfer: Transfer?,
    player: VoicePlayer,
    footer: @Composable () -> Unit,
) {
    val playback by player.playback.collectAsStateWithLifecycle()
    val current = playback?.takeIf { it.messageId == message.id }
    Row(
        Modifier.width(280.dp).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIcon {
            when {
                transfer is Transfer.Running -> ProgressRing(transfer.progress, MaterialTheme.colorScheme.onPrimary)
                file == null -> Icon(Icons.Rounded.Download, stringResource(R.string.download))
                current?.isPlaying == true -> Icon(Icons.Rounded.Pause, stringResource(R.string.pause))
                else -> Icon(Icons.Rounded.PlayArrow, stringResource(R.string.play))
            }
        }
        Column(Modifier.weight(1f)) {
            Waveform(
                content.waveform,
                progress = if (current == null || content.durationMs == 0L) 0f else current.positionMs.toFloat() / content.durationMs,
                onSeek = if (current == null) null else ({ player.seekTo((it * content.durationMs).toLong()) }),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDuration(current?.positionMs ?: content.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (current != null) {
                    Text(
                        formatSpeed(current.speed),
                        Modifier.padding(start = 6.dp).clip(CircleShape).clickable(onClick = player::nextSpeed)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Spacer(Modifier.weight(1f))
                footer()
            }
        }
    }
}

/** The circle at the start of voice messages, files and the like. The whole message reacts to clicks. */
@Composable
private fun RoundIcon(content: @Composable () -> Unit) = Box(
    Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
    contentAlignment = Alignment.Center,
) {
    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.onPrimary, content = content,
    )
}

/** Bars from 0 to 100, of which the played part is dark. */
@Composable
fun Waveform(levels: List<Int>, progress: Float, modifier: Modifier = Modifier, onSeek: ((Float) -> Unit)? = null) {
    val played = MaterialTheme.colorScheme.onSurface
    val rest = played.copy(alpha = 0.3f)
    val seekable = if (onSeek == null) Modifier else Modifier.pointerInput(onSeek) {
        detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) }
    }
    Canvas(modifier.fillMaxWidth().height(28.dp).then(seekable)) {
        val step = 5.dp.toPx()
        val count = (size.width / step).toInt().coerceAtLeast(1)
        for (index in 0 until count) {
            val level = if (levels.isEmpty()) 0 else levels[index * levels.size / count]
            val height = (size.height * level / 100f).coerceIn(3.dp.toPx(), size.height)
            drawRoundRect(
                if ((index + 0.5f) / count <= progress) played else rest,
                Offset(index * step, (size.height - height) / 2),
                Size(3.dp.toPx(), height),
                CornerRadius(2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun DocumentContent(content: MessageContent.Document, isHere: Boolean, transfer: Transfer?, footer: @Composable () -> Unit) {
    val context = LocalContext.current
    IconRow(
        icon = {
            when {
                transfer is Transfer.Running -> ProgressRing(transfer.progress, MaterialTheme.colorScheme.onPrimary)
                isHere -> Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null)
                else -> Icon(Icons.Rounded.Download, stringResource(R.string.download))
            }
        },
        title = content.file.name.ifEmpty { stringResource(R.string.file) },
        detail = Formatter.formatShortFileSize(context, content.file.size),
        footer = footer,
    )
}

@Composable
private fun IconContent(icon: ImageVector?, title: String, detail: String, footer: @Composable () -> Unit) = IconRow(
    icon = { if (icon != null) Icon(icon, null) else Text(title.take(1).uppercase(), style = MaterialTheme.typography.titleMedium) },
    title, detail, footer,
)

@Composable
private fun IconRow(icon: @Composable () -> Unit, title: String, detail: String, footer: @Composable () -> Unit) = Row(
    Modifier.widthIn(min = 200.dp).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RoundIcon(icon)
    Column(Modifier.weight(1f)) {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                detail,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            footer()
        }
    }
}

/** Stands in for something that cannot be shown. */
@Composable
private fun MissingContent(text: String, @StringRes reason: Int, footer: @Composable () -> Unit) =
    Column(Modifier.padding(horizontal = 12.dp, vertical = LocalBubbleSpacing.current.inside.dp)) {
        if (text.isNotBlank()) Text(text)
        Text(stringResource(reason), color = MaterialTheme.colorScheme.onSurfaceVariant, fontStyle = FontStyle.Italic)
        Box(Modifier.align(Alignment.End)) { footer() }
    }

@Composable
private fun CallContent(message: Message, content: MessageContent.Call, footer: @Composable () -> Unit) {
    val isMissed = content.durationSeconds == 0L
    IconContent(
        when {
            isMissed && message.senderId != null -> Icons.AutoMirrored.Rounded.CallMissed
            content.isVideo -> Icons.Rounded.Videocam
            else -> Icons.Rounded.Call
        },
        stringResource(
            when {
                isMissed && message.senderId != null -> R.string.missed_call
                content.isVideo -> R.string.video_call
                else -> R.string.voice_call
            },
        ),
        if (isMissed) stringResource(R.string.no_answer) else formatDuration(content.durationSeconds * 1000),
        footer,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PollContent(
    message: Message,
    content: MessageContent.Poll,
    reactions: Map<Long, List<Reaction>>,
    actions: MessageActions,
    footer: @Composable () -> Unit,
) {
    val votes = content.options.map { reactions[it.token].orEmpty() }
    val voters = votes.flatten().distinctBy { it.memberId }.size
    Column(Modifier.width(280.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(content.question, style = MaterialTheme.typography.titleMedium)
        content.options.forEachIndexed { index, option ->
            val isChosen = votes[index].any { it.memberId.isEmpty() }
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraSmall)
                    .combinedClickable(onLongClick = { actions.longClick(message) }) { if (option.token != 0L) actions.vote(message, option.token) }.padding(vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (isChosen) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        if (isChosen) stringResource(R.string.your_vote) else null,
                        Modifier.size(20.dp),
                        if (isChosen) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                    )
                    Text(option.text, Modifier.weight(1f))
                    if (votes[index].isNotEmpty()) Text("${votes[index].size}", style = MaterialTheme.typography.labelLarge)
                }
                LinearProgressIndicator(
                    progress = { if (voters == 0) 0f else votes[index].size.toFloat() / voters },
                    Modifier.fillMaxWidth().padding(start = 28.dp),
                    color = MaterialTheme.colorScheme.tertiary,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                    drawStopIndicator = {},
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.voters, voters, voters),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            footer()
        }
    }
}
