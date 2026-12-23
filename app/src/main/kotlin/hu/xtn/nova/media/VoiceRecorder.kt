package hu.xtn.nova.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.sqrt

/** A finished voice message. [waveform] holds bar heights from 0 to 100. */
class Recording(val localFile: String, val durationMs: Long, val waveform: List<Int>)

/** Records one voice message at a time. */
class VoiceRecorder(private val context: Context, private val files: MediaFiles) {
    private class Session(val recorder: MediaRecorder, val name: String, val startedAt: Long) {
        val levels = mutableListOf<Int>()
        val durationMs get() = SystemClock.elapsedRealtime() - startedAt
    }

    private var session: Session? = null

    /** Records as long as this is collected, and emits the loudness from 0 to 100 a few times a second. Then [finish] or [discard]. */
    fun record(): Flow<List<Int>> = flow {
        discard()
        val current = start().also { session = it }
        while (session === current) {
            emit(current.levels.toList())
            delay(LEVEL_INTERVAL_MS)
            if (session === current) current.levels += loudness(current.recorder.maxAmplitude)
        }
    }

    fun finish(): Recording? {
        val finished = session ?: return null
        val durationMs = finished.durationMs
        session = null
        if (!stop(finished) || durationMs < SHORTEST_MS) {
            files[finished.name].delete()
            return null
        }
        return Recording(finished.name, durationMs, waveform(finished.levels))
    }

    fun discard() {
        val discarded = session ?: return
        session = null
        stop(discarded)
        files[discarded.name].delete()
    }

    private fun start(): Session {
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        val name = files.newName("m4a")
        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioChannels(1)
        recorder.setAudioSamplingRate(44_100)
        recorder.setAudioEncodingBitRate(64_000)
        recorder.setOutputFile(files[name].path)
        recorder.prepare()
        recorder.start()
        return Session(recorder, name, SystemClock.elapsedRealtime())
    }

    private fun stop(session: Session): Boolean = try {
        session.recorder.stop()
        true
    } catch (_: RuntimeException) {
        false // stopped before anything was recorded
    } finally {
        session.recorder.release()
    }

    companion object {
        const val LEVEL_INTERVAL_MS = 80L
        private const val SHORTEST_MS = 700L
        private const val BARS = 36

        /** Quiet speech should be visible too, hence the root. */
        private fun loudness(amplitude: Int): Int = (sqrt(amplitude / 32_767f) * 100).toInt().coerceIn(0, 100)

        private fun waveform(levels: List<Int>): List<Int> = if (levels.size <= BARS) levels
        else List(BARS) { bar -> levels.subList(bar * levels.size / BARS, (bar + 1) * levels.size / BARS).max() }
    }
}
