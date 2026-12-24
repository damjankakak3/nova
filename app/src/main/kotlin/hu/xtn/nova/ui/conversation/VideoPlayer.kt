package hu.xtn.nova.ui.conversation

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import hu.xtn.nova.R
import hu.xtn.nova.ui.components.formatDuration
import hu.xtn.nova.ui.components.formatSpeed
import java.io.File
import kotlinx.coroutines.delay

private const val SKIP_MS = 10_000L
private const val FAST = 2f
private val Speeds = listOf(1f, 1.5f, 2f, 0.5f)

/** A video in the viewer, and what its controls show of it. Belongs to the main thread. */
@Stable
@androidx.annotation.OptIn(UnstableApi::class)
class VideoPlayback(context: Context, file: File) {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build()

    /** The width of the picture by its height, once that is known. */
    var ratio by mutableStateOf<Float?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var hasEnded by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0)
        private set
    var durationMs by mutableLongStateOf(0)
        private set
    var speed by mutableFloatStateOf(Speeds.first())
        private set
    var isMuted by mutableStateOf(false)
        private set

    /** Plays faster for as long as a finger rests on the video. */
    var isFast by mutableStateOf(false)
        private set

    /** Grows with everything the user does, which keeps the controls on the screen. */
    var actions by mutableIntStateOf(0)
        private set

    private var playsAfterScrubbing: Boolean? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                hasEnded = player.playbackState == Player.STATE_ENDED
                isPlaying = player.playWhenReady && !hasEnded
                durationMs = player.duration.coerceAtLeast(0)
                player.videoSize.run { if (height > 0) ratio = width * pixelWidthHeightRatio / height }
                refreshPosition()
            }
        })
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
    }

    fun refreshPosition() {
        positionMs = player.currentPosition
    }

    fun playOrPause() {
        actions++
        if (hasEnded) seekTo(0)
        if (isPlaying) player.pause() else player.play()
    }

    fun skip(byMs: Long) {
        actions++
        seekTo(player.currentPosition + byMs)
    }

    /** Follows the finger on the seek bar, roughly but quickly. */
    fun scrubTo(positionMs: Long) {
        if (playsAfterScrubbing == null) {
            playsAfterScrubbing = isPlaying
            player.pause()
        }
        seekTo(positionMs, SeekParameters.CLOSEST_SYNC)
    }

    fun finishScrubbing() {
        seekTo(positionMs)
        if (playsAfterScrubbing == true) player.play()
        playsAfterScrubbing = null
    }

    fun nextSpeed() {
        actions++
        speed = Speeds[(Speeds.indexOf(speed) + 1) % Speeds.size]
        player.setPlaybackSpeed(speed)
    }

    fun playFast(isOn: Boolean) {
        if (isFast == isOn) return
        isFast = isOn
        player.setPlaybackSpeed(if (isOn) FAST else speed)
    }

    fun toggleSound() {
        actions++
        isMuted = !isMuted
        player.volume = if (isMuted) 0f else 1f
    }

    private fun seekTo(positionMs: Long, precision: SeekParameters = SeekParameters.EXACT) {
        this.positionMs = positionMs.coerceIn(0, durationMs)
        player.setSeekParameters(precision)
        player.seekTo(this.positionMs)
    }
}

/** Plays [file] while it [isCurrent]. The bars of the viewer show the rest of the controls of what [onShown] has got. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPage(file: File, isCurrent: Boolean, showsControls: Boolean, onTap: () -> Unit, onShown: (VideoPlayback?) -> Unit) {
    val context = LocalContext.current
    val playback = remember(file) { VideoPlayback(context, file) }
    DisposableEffect(playback) { onDispose(playback.player::release) }
    LifecycleStartEffect(playback) { onStopOrDispose { playback.player.pause() } }
    LaunchedEffect(playback, isCurrent) { if (isCurrent) playback.player.play() else playback.player.pause() }
    if (isCurrent) DisposableEffect(playback) {
        onShown(playback)
        onDispose { onShown(null) }
    }

    val zoom = remember(playback, LocalConfiguration.current.orientation) { Zoom { playback.ratio } }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Box(Modifier.fillMaxSize().zoomed(zoom), Alignment.Center) {
            key(playback) {
                AndroidView(
                    { TextureView(it).also(playback.player::setVideoTextureView) },
                    Modifier.aspectRatio(playback.ratio ?: 1f),
                    update = { it.keepScreenOn = playback.isPlaying },
                )
            }
        }
        Gestures(playback, zoom, showsHints = !showsControls, onTap)
        AnimatedVisibility(showsControls, enter = fadeIn(), exit = fadeOut()) {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.Rounded.Replay10, stringResource(R.string.back_10_seconds), 52) { playback.skip(-SKIP_MS) }
                when {
                    playback.hasEnded -> RoundButton(Icons.Rounded.Replay, stringResource(R.string.play), 72, playback::playOrPause)
                    playback.isPlaying -> RoundButton(Icons.Rounded.Pause, stringResource(R.string.pause), 72, playback::playOrPause)
                    else -> RoundButton(Icons.Rounded.PlayArrow, stringResource(R.string.play), 72, playback::playOrPause)
                }
                RoundButton(Icons.Rounded.Forward10, stringResource(R.string.forward_10_seconds), 52) { playback.skip(SKIP_MS) }
            }
        }
    }
}

/** A tap shows or hides the controls, a double tap skips towards its side, holding plays faster, and two fingers zoom. */
@Composable
private fun Gestures(playback: VideoPlayback, zoom: Zoom, showsHints: Boolean, onTap: () -> Unit) {
    val currentOnTap by rememberUpdatedState(onTap)
    var skipped by remember { mutableStateOf<Skip?>(null) }
    LaunchedEffect(skipped) {
        delay(600)
        skipped = null
    }
    Box(
        Modifier.fillMaxSize().pointerInput(playback) {
            detectTapGestures(
                onPress = {
                    tryAwaitRelease()
                    playback.playFast(false)
                },
                onLongPress = { if (playback.isPlaying) playback.playFast(true) },
                onDoubleTap = {
                    val isForward = it.x > size.width / 2
                    playback.skip(if (isForward) SKIP_MS else -SKIP_MS)
                    skipped = Skip(isForward)
                },
                onTap = { currentOnTap() },
            )
        }.zoomGestures(zoom),
    ) {
        skipped?.takeIf { showsHints }?.let {
            val side = if (it.isForward) Alignment.CenterEnd else Alignment.CenterStart
            Hint(if (it.isForward) Icons.Rounded.Forward10 else Icons.Rounded.Replay10, Modifier.align(side).padding(horizontal = 32.dp))
        }
        if (playback.isFast) {
            Text(
                formatSpeed(FAST),
                Modifier.align(Alignment.TopCenter).padding(top = 120.dp).background(Scrim, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Not a data class, so that skipping again shows the hint for longer. */
private class Skip(val isForward: Boolean)

/** Where the video is, and how it is played. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoControls(playback: VideoPlayback, modifier: Modifier = Modifier) = Column(modifier.padding(horizontal = 16.dp)) {
    LaunchedEffect(playback, playback.isPlaying) {
        while (playback.isPlaying) {
            playback.refreshPosition()
            delay(50)
        }
    }
    val label = stringResource(R.string.position)
    Slider(
        value = playback.positionMs.toFloat(),
        onValueChange = { playback.scrubTo(it.toLong()) },
        modifier = Modifier.semantics { contentDescription = label },
        onValueChangeFinished = playback::finishScrubbing,
        thumb = { Box(Modifier.size(16.dp).background(Color.White, CircleShape)) },
        track = {
            val colors = SliderDefaults.colors(activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f))
            SliderDefaults.Track(it, Modifier.height(4.dp), colors = colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp)
        },
        valueRange = 0f..playback.durationMs.coerceAtLeast(1).toFloat(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${formatDuration(playback.positionMs)} / ${formatDuration(playback.durationMs)}",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
        )
        TextButton(playback::nextSpeed) { Text(formatSpeed(playback.speed), color = Color.White) }
        IconButton(playback::toggleSound) {
            if (playback.isMuted) Icon(Icons.AutoMirrored.Rounded.VolumeOff, stringResource(R.string.unmute))
            else Icon(Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.mute))
        }
        RotateButton()
    }
}

/** Turns the screen, also if the phone does not turn it by itself. */
@Composable
private fun RotateButton() {
    val activity = LocalActivity.current ?: return
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    IconButton({
        activity.requestedOrientation =
            if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }) {
        Icon(Icons.Rounded.ScreenRotation, stringResource(R.string.rotate))
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, size: Int, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(size.dp).background(Scrim, CircleShape)) { Icon(icon, label, Modifier.size((size * 0.55f).dp)) }

@Composable
private fun Hint(icon: ImageVector, modifier: Modifier) =
    Box(modifier.size(64.dp).background(Scrim, CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(32.dp)) }

/** Keeps white controls readable on any picture. */
private val Scrim = Color.Black.copy(alpha = 0.45f)
