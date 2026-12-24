package hu.xtn.nova.ui.conversation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize

/** How far a photo or video is enlarged, and which part of it is seen. [ratio] is its width by its height, once that is known. */
@Stable
class Zoom(private val ratio: () -> Float?) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    val isEnlarged get() = scale > 1f

    /** Enlarges by [factor] and moves by [pan]. What is at [center] of the [frame] stays under the fingers. */
    fun change(factor: Float, center: Offset, pan: Offset, frame: IntSize) {
        val before = scale
        scale = (scale * factor).coerceIn(1f, LARGEST)
        val fromMiddle = center - Offset(frame.width / 2f, frame.height / 2f)
        val moved = fromMiddle - (fromMiddle - offset) * (scale / before) + pan
        // Only as far as there is something to see.
        val shape = ratio() ?: (frame.width.toFloat() / frame.height)
        val width = minOf(frame.width.toFloat(), frame.height * shape)
        val maxX = ((width * scale - frame.width) / 2).coerceAtLeast(0f)
        val maxY = ((width / shape * scale - frame.height) / 2).coerceAtLeast(0f)
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
    }

    fun toggle(center: Offset, frame: IntSize) = change(if (isEnlarged) 1 / scale else DOUBLE_TAP, center, Offset.Zero, frame)

    private companion object {
        const val LARGEST = 6f
        const val DOUBLE_TAP = 2.5f
    }
}

/** Enlarges with two fingers, then moves with one. Swipes and taps are left to others otherwise. */
fun Modifier.zoomGestures(zoom: Zoom) = pointerInput(zoom) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var moved = Offset.Zero
        do {
            val event = awaitPointerEvent()
            val center = event.calculateCentroid(useCurrent = false)
            val pan = event.calculatePan()
            moved += pan
            val isMeant = event.changes.size > 1 || zoom.isEnlarged && moved.getDistance() > viewConfiguration.touchSlop
            if (isMeant && center.isSpecified) {
                zoom.change(event.calculateZoom(), center, pan, size)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

fun Modifier.zoomed(zoom: Zoom) = graphicsLayer {
    scaleX = zoom.scale
    scaleY = zoom.scale
    translationX = zoom.offset.x
    translationY = zoom.offset.y
}
