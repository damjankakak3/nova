package hu.xtn.nova.ui.calls

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoTrack

/** Draws [track], cropped to the size of the view. */
@Composable
fun Video(track: VideoTrack, egl: EglBase.Context, modifier: Modifier = Modifier, isMirrored: Boolean = false) = key(track) {
    AndroidView(
        factory = { VideoView(it, track, egl) },
        modifier = modifier,
        update = { it.setMirrored(isMirrored) },
        onRelease = VideoView::release,
    )
}

/** Unlike the view of WebRTC this one is a texture, so it can have round corners and lie on top of another. */
private class VideoView(context: Context, private val track: VideoTrack, egl: EglBase.Context) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private val renderer = EglRenderer("video")

    init {
        renderer.init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer())
        surfaceTextureListener = this
        // The track is disposed together with the call, possibly before this view.
        runCatching { track.addSink(renderer) }
    }

    fun setMirrored(isMirrored: Boolean) = renderer.setMirror(isMirrored)

    fun release() {
        runCatching { track.removeSink(renderer) }
        renderer.release()
    }

    override fun onLayout(isChanged: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(isChanged, left, top, right, bottom)
        if (bottom > top) renderer.setLayoutAspectRatio((right - left).toFloat() / (bottom - top))
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = renderer.createEglSurface(texture)

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        renderer.releaseEglSurface(texture::release)
        return false
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
