package hu.xtn.nova.ui.conversation

import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
private val Shade = Color.Black.copy(alpha = 0.7f)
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
            Modifier.fillMaxWidth().background(TopShade)
                .windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 28.dp),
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
                Modifier.fillMaxWidth().background(BottomShade).padding(top = 28.dp)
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

/** Zooms with two fingers or a double tap. */
@Composable
private fun ZoomableImage(model: Any, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    var ratio by remember { mutableStateOf<Float?>(null) }
    val zoom = remember(LocalConfiguration.current.orientation) { Zoom { ratio } }
    AsyncImage(
        model,
        null,
        Modifier.fillMaxSize()
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { zoom.toggle(it, size) }, onTap = { currentOnTap() }) }
            .zoomGestures(zoom)
            .zoomed(zoom),
        onSuccess = { state -> ratio = state.result.image.run { width.toFloat() / height } },
        contentScale = ContentScale.Fit,
    )
}

/** The bars fade out towards the picture, as an edge would cut it in two. */
private val TopShade = Brush.verticalGradient(0f to Shade, 0.6f to Shade.copy(alpha = 0.45f), 1f to Color.Transparent)
private val BottomShade = Brush.verticalGradient(0f to Color.Transparent, 0.4f to Shade.copy(alpha = 0.45f), 1f to Shade)
