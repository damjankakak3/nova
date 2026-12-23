package hu.xtn.nova.ui.conversation

import android.annotation.SuppressLint
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.DarkSystemBars
import hu.xtn.nova.ui.components.formatDuration
import java.io.IOException
import kotlinx.coroutines.delay

private const val LONGEST_SECONDS = 60

/** Records a short round video and sends it. The camera permissions have been granted before this opens. */
@SuppressLint("MissingPermission") // the attachment sheet asks for the camera and the microphone
@Composable
fun VideoNoteScreen(chatId: Long, onClose: () -> Unit) {
    DarkSystemBars()
    val context = LocalContext.current
    val session = LocalSession.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.VIDEO_CAPTURE)
            cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
            videoCaptureQualitySelector = QualitySelector.from(Quality.SD)
            bindToLifecycle(lifecycleOwner)
        }
    }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    val name = remember { session.files.newName("mp4") }
    var isWanted by remember { mutableStateOf(false) }

    fun start() {
        val output = FileOutputOptions.Builder(session.files[name]).build()
        recording = controller.startRecording(output, AudioConfig.create(true), ContextCompat.getMainExecutor(context)) { event ->
            if (event !is VideoRecordEvent.Finalize) return@startRecording
            if (isWanted) session.sendVideoNote(chatId, name) else session.files[name].delete()
        }
    }

    LaunchedEffect(recording) {
        while (recording != null && seconds < LONGEST_SECONDS) {
            delay(1_000)
            seconds++
        }
        if (seconds >= LONGEST_SECONDS) {
            isWanted = true
            onClose()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            recording?.stop()
            controller.unbind()
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Black).systemBarsPadding(),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            AndroidView(
                {
                    PreviewView(it).apply {
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE // can be clipped to a circle
                        this.controller = controller
                    }
                },
                Modifier.size(300.dp).clip(CircleShape),
            )
            CircularProgressIndicator({ seconds.toFloat() / LONGEST_SECONDS }, Modifier.size(312.dp), Color.White, trackColor = Color.Transparent)
        }
        Text(formatDuration(seconds * 1000L), color = Color.White, style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton(onClose, Modifier.size(56.dp)) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel), tint = Color.White) }
            if (recording == null) {
                IconButton(::start, Modifier.size(76.dp).clip(CircleShape).background(Color.White)) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFFD32F2F)))
                }
                IconButton(
                    {
                        val isFront = controller.cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA
                        controller.cameraSelector = if (isFront) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                    },
                    Modifier.size(56.dp),
                ) { Icon(Icons.Rounded.Cameraswitch, stringResource(R.string.switch_camera), tint = Color.White) }
            } else {
                IconButton({ isWanted = true; onClose() }, Modifier.size(76.dp).clip(CircleShape).background(Color.White)) {
                    Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.send), tint = Color.Black)
                }
                Box(Modifier.size(56.dp))
            }
        }
    }
}

private fun AccountSession.sendVideoNote(chatId: Long, name: String) = launch {
    try {
        chats.send(chatId, preparer.videoNote(name))
    } catch (failure: IOException) {
        Log.w("Nova", "the video note cannot be read", failure)
    }
}
