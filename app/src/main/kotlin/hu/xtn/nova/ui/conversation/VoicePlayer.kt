package hu.xtn.nova.ui.conversation

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class Playback(val messageId: Long, val isPlaying: Boolean, val positionMs: Long, val speed: Float)

/** Plays the voice messages of a conversation, one at a time. Belongs to the main thread. */
class VoicePlayer(private val context: Context, private val scope: CoroutineScope) {
    private val _playback = MutableStateFlow<Playback?>(null)
    private var progress: Job? = null
    private var speed = 1f

    /** The message that is loaded, or null. */
    val playback: StateFlow<Playback?> = _playback.asStateFlow()

    private val player = lazy {
        val speech = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        ExoPlayer.Builder(context).setAudioAttributes(speech, true).setHandleAudioBecomingNoisy(true).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = follow(isPlaying)
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) stop()
                }
            })
        }
    }

    fun toggle(messageId: Long, file: File) {
        if (_playback.value?.messageId == messageId) return player.value.run { if (isPlaying) pause() else play() }
        player.value.run {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            setPlaybackSpeed(speed)
            prepare()
            play()
        }
        _playback.value = Playback(messageId, isPlaying = true, positionMs = 0, speed)
    }

    fun seekTo(positionMs: Long) {
        if (_playback.value == null) return
        player.value.seekTo(positionMs)
        _playback.update { it?.copy(positionMs = positionMs) }
    }

    fun nextSpeed() {
        speed = if (speed >= 2f) 1f else speed + 0.5f
        player.value.setPlaybackSpeed(speed)
        _playback.update { it?.copy(speed = speed) }
    }

    fun stop() {
        if (player.isInitialized()) player.value.stop()
        _playback.value = null
    }

    fun release() {
        if (player.isInitialized()) player.value.release()
    }

    private fun follow(isPlaying: Boolean) {
        progress?.cancel()
        _playback.update { it?.copy(isPlaying = isPlaying) }
        if (isPlaying) progress = scope.launch {
            while (true) {
                _playback.update { it?.copy(positionMs = player.value.currentPosition) }
                delay(50)
            }
        }
    }
}
