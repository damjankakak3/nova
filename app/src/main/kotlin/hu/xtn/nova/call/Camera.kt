package hu.xtn.nova.call

import android.content.Context
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoTrack

/** The phone's camera as something to send. Films from its creation until [close]. */
class Camera(context: Context, factory: PeerConnectionFactory, egl: EglBase.Context) {
    private val cameras = Camera2Enumerator(context)
    private val capturer: CameraVideoCapturer
    private val frames = SurfaceTextureHelper.create("camera", egl)
    private val source = factory.createVideoSource(false)
    val track: VideoTrack = factory.createVideoTrack("camera", source)

    var isFront = true
        private set

    init {
        val name = cameras.deviceNames.firstOrNull(cameras::isFrontFacing) ?: cameras.deviceNames.first()
        isFront = cameras.isFrontFacing(name)
        capturer = cameras.createCapturer(name, null)
        capturer.initialize(frames, context, source.capturerObserver)
        capturer.startCapture(1280, 720, 30)
    }

    fun flip(onFlipped: () -> Unit) {
        val name = cameras.deviceNames.firstOrNull { cameras.isFrontFacing(it) != isFront } ?: return
        capturer.switchCamera(
            object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                    isFront = isFrontCamera
                    onFlipped()
                }

                override fun onCameraSwitchError(error: String?) = Unit
            },
            name,
        )
    }

    fun close() {
        capturer.stopCapture()
        capturer.dispose()
        track.dispose()
        source.dispose()
        frames.dispose()
    }
}
