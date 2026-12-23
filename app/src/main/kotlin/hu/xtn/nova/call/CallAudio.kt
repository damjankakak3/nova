package hu.xtn.nova.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile

enum class SoundOutput { EARPIECE, SPEAKER, WIRED, BLUETOOTH }

/** Where the voices of a call come out. */
interface CallSound {
    val outputs: StateFlow<Set<SoundOutput>>
    val output: StateFlow<SoundOutput>
    fun use(output: SoundOutput)
}

/** Rings, and leads the sound of a call to the ear, the speaker or a headset. */
class CallAudio(private val context: Context) : CallSound {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _outputs = MutableStateFlow(setOf(SoundOutput.EARPIECE, SoundOutput.SPEAKER))
    private val _output = MutableStateFlow(SoundOutput.EARPIECE)
    override val outputs: StateFlow<Set<SoundOutput>> = _outputs.asStateFlow()
    override val output: StateFlow<SoundOutput> = _output.asStateFlow()

    /** Returns when the call is over. */
    suspend fun accompany(call: Call) {
        val phases = call.state.map { it.phase }.distinctUntilChanged()
        if (call.isIncoming) phases.until { it != CallPhase.RINGING }.collectLatest { if (it == CallPhase.RINGING) ring() }
        if (call.state.value.phase == CallPhase.ENDED) return
        takeOver(if (call.isVideo) SoundOutput.SPEAKER else SoundOutput.EARPIECE) {
            phases.until { it == CallPhase.ENDED }.collectLatest { if (it == CallPhase.CALLING) playRingback() }
        }
    }

    /** Includes the last phase, so that what went on before it is cancelled. */
    private fun Flow<CallPhase>.until(isLast: (CallPhase) -> Boolean) = transformWhile {
        emit(it)
        !isLast(it)
    }

    private suspend fun ring() {
        val ringtone = RingtoneManager.getRingtone(context, RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE))
        ringtone?.audioAttributes = RINGING
        val vibrator = context.getSystemService(Vibrator::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_SILENT) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 1200), 0), RINGING)
        }
        try {
            while (true) {
                if (ringtone?.isPlaying == false) ringtone.play() // looping by itself needs Android 9
                delay(500)
            }
        } finally {
            ringtone?.stop()
            vibrator.cancel()
        }
    }

    private suspend fun playRingback() {
        val tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70)
        try {
            tone.startTone(ToneGenerator.TONE_SUP_RINGTONE)
            awaitCancellation()
        } finally {
            tone.release()
        }
    }

    private suspend fun takeOver(first: SoundOutput, use: suspend () -> Unit) {
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(CallMedia.VOICE).build()
        val devices = Devices(first)
        audio.requestAudioFocus(focus)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        try {
            use()
        } finally {
            audio.unregisterAudioDeviceCallback(devices)
            holdScreen(SoundOutput.SPEAKER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice() else useBefore12(SoundOutput.EARPIECE)
            audio.mode = AudioManager.MODE_NORMAL
            audio.abandonAudioFocusRequest(focus)
        }
    }

    /** Called with all devices at the beginning, and then whenever a headset comes or goes. */
    private inner class Devices(private val first: SoundOutput) : AudioDeviceCallback() {
        private var preferred: SoundOutput? = null

        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
            refresh()
            val headset = added.mapNotNull { it.asOutput() }.filter { it in outputs.value }.maxOrNull()?.takeIf { it >= SoundOutput.WIRED }
            if (headset != null || preferred == null) use(headset ?: first.takeIf { it in outputs.value } ?: SoundOutput.SPEAKER)
            preferred = output.value
        }

        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) {
            refresh()
            if (output.value !in outputs.value) use(first.takeIf { it in outputs.value } ?: SoundOutput.SPEAKER)
        }

        private fun refresh() {
            _outputs.value = devices().mapNotNull { it.asOutput() }.toSortedSet()
        }
    }

    private fun devices(): List<AudioDeviceInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.availableCommunicationDevices
        else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()

    override fun use(output: SoundOutput) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            devices().firstOrNull { it.asOutput() == output }?.let(audio::setCommunicationDevice)
        } else {
            useBefore12(output)
        }
        _output.value = output
        holdScreen(output)
    }

    @Suppress("DEPRECATION") // there is no other way before Android 12
    private fun useBefore12(output: SoundOutput) {
        audio.isSpeakerphoneOn = output == SoundOutput.SPEAKER
        if (output == SoundOutput.BLUETOOTH) audio.startBluetoothSco() else audio.stopBluetoothSco()
        audio.isBluetoothScoOn = output == SoundOutput.BLUETOOTH
    }

    private val screenLock: PowerManager.WakeLock? = context.getSystemService(PowerManager::class.java)
        .takeIf { it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) }
        ?.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "nova:ear")

    /** Switches the screen off at the ear. */
    @SuppressLint("WakelockTimeout") // released when the call ends
    private fun holdScreen(output: SoundOutput) {
        val lock = screenLock ?: return
        if (output == SoundOutput.EARPIECE && !lock.isHeld) lock.acquire()
        if (output != SoundOutput.EARPIECE && lock.isHeld) lock.release()
    }

    private fun AudioDeviceInfo.asOutput(): SoundOutput? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> SoundOutput.EARPIECE
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> SoundOutput.SPEAKER
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> SoundOutput.WIRED
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID -> SoundOutput.BLUETOOTH
        else -> null
    }

    private companion object {
        val RINGING: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }
}
