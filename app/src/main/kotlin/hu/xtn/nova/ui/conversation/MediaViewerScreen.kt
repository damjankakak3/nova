package hu.xtn.nova.ui.conversation

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.remoteFile
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.formatDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private val ViewableTypes = listOf(MessageType.PHOTO, MessageType.VIDEO, MessageType.VIDEO_NOTE, MessageType.GIF)

/** Shows a photo or video, and by swiping the others of the same chat. */
@Composable
fun MediaViewerScreen(messageId: Long, onBack: () -> Unit) {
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
                MediaPage(messages[page], isCurrent = page == pager.currentPage)
            }
            messages.getOrNull(pager.currentPage)?.let { ViewerBars(it, onBack) }
        }
    }
}

@Composable
private fun ViewerBars(shown: Message, onBack: () -> Unit) {
    val context = LocalContext.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    var isSaved by remember(shown.id) { mutableStateOf(false) }
    val message by session.database.messages().observe(shown.id).let { flow -> produceState<Message?>(shown, shown.id) { flow.collect { value = it } } }
    val file = session.files.find(message?.localFile)
    val name = shown.content.remoteFile?.name.orEmpty()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).statusBarsPadding().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onBack)
            Text(formatDateTime(context, shown.sentAt), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (file != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !isSaved) {
                    IconButton({ scope.launch { isSaved = context.saveToGallery(file, name) } }) {
                        Icon(Icons.Rounded.Download, stringResource(R.string.save))
                    }
                }
                IconButton({ context.share(session.files.share(file.name, name), name) }) {
                    Icon(Icons.Rounded.Share, stringResource(R.string.share))
                }
            }
        }
        Box(Modifier.weight(1f))
        val caption = shown.text
        if (caption.isNotEmpty()) {
            Text(caption, Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).navigationBarsPadding().padding(16.dp))
        }
    }
}

@Composable
private fun MediaPage(shown: Message, isCurrent: Boolean) {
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
        content is MessageContent.Video || content is MessageContent.VideoNote -> VideoPlayer(file!!, isCurrent)
        else -> ZoomableImage(file ?: gifUrl)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(file: File, isCurrent: Boolean) {
    val context = LocalContext.current
    val player = remember(file) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            repeatMode = Player.REPEAT_MODE_OFF
            prepare()
        }
    }
    LaunchedEffect(isCurrent) { if (isCurrent) player.play() else player.pause() }
    DisposableEffect(player) { onDispose(player::release) }
    AndroidView(
        { PlayerView(it).apply { setShowNextButton(false); setShowPreviousButton(false); controllerAutoShow = false } },
        Modifier.fillMaxSize().navigationBarsPadding(),
        update = { it.player = player },
        onRelease = { it.player = null },
    )
}

/** Zooms with two fingers or a double tap. Swipes are left to the pager while the picture is not enlarged. */
@Composable
private fun ZoomableImage(model: Any) {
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
                detectTapGestures(onDoubleTap = { transform(if (scale > 1f) 1 / scale else 2.5f, Offset.Zero, size.width, size.height) })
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

@RequiresApi(Build.VERSION_CODES.Q)
private suspend fun Context.saveToGallery(file: File, name: String): Boolean = withContext(Dispatchers.IO) {
    val type = mimeType(name).takeIf { it != "*/*" } ?: mimeType(file.name)
    val isVideo = type.startsWith("video/")
    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val directory = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name.ifEmpty { file.name })
        put(MediaStore.MediaColumns.MIME_TYPE, type)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/Nova")
    }
    try {
        val target = contentResolver.insert(collection, values) ?: return@withContext false
        contentResolver.openOutputStream(target)?.use { output -> file.inputStream().use { it.copyTo(output) } } != null
    } catch (_: IOException) {
        false
    }
}
