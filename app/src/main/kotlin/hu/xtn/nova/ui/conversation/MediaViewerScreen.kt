package hu.xtn.nova.ui.conversation

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.DarkSystemBars
import hu.xtn.nova.ui.components.FullScreen
import hu.xtn.nova.ui.components.formatDateTime
import hu.xtn.nova.ui.components.formatted
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val BARS_TIME_MS = 3_000L
private val ViewableTypes = listOf(MessageType.PHOTO, MessageType.VIDEO, MessageType.VIDEO_NOTE, MessageType.GIF)

/** Shows a photo or video, and by swiping the others of the same chat. */
@Composable
fun MediaViewerScreen(messageId: Long, onBack: () -> Unit) {
    DarkSystemBars()
    var showsBars by remember { mutableStateOf(true) }
    var playback by remember { mutableStateOf<VideoPlayback?>(null) }
    FullScreen(!showsBars)
    LaunchedEffect(showsBars, playback?.isPlaying, playback?.actions) {
        if (showsBars && playback?.isPlaying == true) {
            delay(BARS_TIME_MS)
            showsBars = false
        }
    }
    val activity = LocalActivity.current
    DisposableEffect(activity) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }

    val session = LocalSession.current
    val media by produceState<List<Message>?>(null, messageId) {
        val dao = session.database.messages()
        val chatId = dao.find(messageId)?.chatId ?: return@produceState onBack()
        value = dao.observeMedia(chatId, ViewableTypes).first().reversed()
    }
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val messages = media ?: return@Box
            val pager = rememberPagerState(messages.indexOfFirst { it.id == messageId }.coerceAtLeast(0)) { messages.size }
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { messages[it].id }) { page ->
                MediaPage(messages[page], isCurrent = page == pager.currentPage, showsBars, { showsBars = !showsBars }, { playback = it })
            }
            AnimatedVisibility(showsBars, enter = fadeIn(), exit = fadeOut()) {
                messages.getOrNull(pager.currentPage)?.let { ViewerBars(it, playback, onBack) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewerBars(shown: Message, playback: VideoPlayback?, onBack: () -> Unit) {
    val context = LocalContext.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    var isSaved by remember(shown.id) { mutableStateOf(false) }
    val message by session.database.messages().observe(shown.id).let { flow -> produceState<Message?>(shown, shown.id) { flow.collect { value = it } } }
    val file = session.files.find(message?.localFile)
    val name = shown.content.remoteFile?.name.orEmpty()
    // The bars of the system do not count as hidden, or everything would jump while it fades.
    val edges = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f))
                .windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onBack)
            Text(formatDateTime(context, shown.sentAt), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (file != null) {
                if (CanSaveToPhone && !isSaved) {
                    IconButton({ scope.launch { isSaved = context.saveToPhone(file, name) } }) {
                        Icon(Icons.Rounded.Download, stringResource(R.string.save))
                    }
                }
                IconButton({ context.share(session.files.share(file.name, name), name) }) {
                    Icon(Icons.Rounded.Share, stringResource(R.string.share))
                }
            }
        }
        Box(Modifier.weight(1f))
        val caption = formatted(shown.text).text
        if (caption.isNotEmpty() || playback != null) {
            Column(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f))
                    .windowInsetsPadding(edges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            ) {
                if (caption.isNotEmpty()) Text(caption, Modifier.padding(16.dp))
                if (playback != null) VideoControls(playback)
            }
        }
    }
}

@Composable
private fun MediaPage(shown: Message, isCurrent: Boolean, showsBars: Boolean, onTap: () -> Unit, onVideo: (VideoPlayback?) -> Unit) {
    val session = LocalSession.current
    val message by produceState(shown, shown.id) { session.database.messages().observe(shown.id).collect { if (it != null) value = it } }
    val file = remember(message.localFile) { session.files.find(message.localFile) }
    val content = message.content
    val gifUrl = (content as? MessageContent.Gif)?.url.orEmpty()
    LaunchedEffect(isCurrent) { if (isCurrent && file == null && gifUrl.isEmpty()) session.media.download(message) }
    when {
        file == null && gifUrl.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            message.thumbnail?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            CircularProgressIndicator(color = Color.White)
        }
        content is MessageContent.Video || content is MessageContent.VideoNote -> VideoPage(file!!, isCurrent, showsBars, onTap, onVideo)
        else -> ZoomableImage(file ?: gifUrl, onTap)
    }
}

/** Zooms with two fingers or a double tap. Swipes are left to the pager while the picture is not enlarged. */
@Composable
private fun ZoomableImage(model: Any, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    fun transform(zoom: Float, pan: Offset, width: Int, height: Int) {
        scale = (scale * zoom).coerceIn(1f, 6f)
        val maxX = width * (scale - 1) / 2
        val maxY = height * (scale - 1) / 2
        offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
    }

    AsyncImage(
        model,
        null,
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { transform(if (scale > 1f) 1 / scale else 2.5f, Offset.Zero, size.width, size.height) },
                    onTap = { currentOnTap() },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            transform(event.calculateZoom(), event.calculatePan(), size.width, size.height)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        contentScale = ContentScale.Fit,
    )
}
