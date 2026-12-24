package hu.xtn.nova.ui.conversation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ZoomTest {
    private val frame = IntSize(1000, 2000)
    private val middle = Offset(500f, 1000f)

    private fun assertOffset(x: Float, y: Float, zoom: Zoom) {
        assertEquals(x, zoom.offset.x, 0.01f)
        assertEquals(y, zoom.offset.y, 0.01f)
    }

    @Test
    fun `what is under the fingers stays there`() {
        val zoom = Zoom { null }
        zoom.change(2f, Offset(750f, 1000f), Offset.Zero, frame)
        assertOffset(-250f, 0f, zoom)
        zoom.change(1.5f, Offset(750f, 1000f), Offset.Zero, frame)
        assertOffset(-500f, 0f, zoom)
    }

    @Test
    fun `an enlarged picture cannot be moved out of sight`() {
        val square = Zoom { 1f }
        square.change(2f, middle, Offset(5000f, 5000f), frame)
        assertOffset(500f, 0f, square)
        val wide = Zoom { 2f }
        wide.change(6f, middle, Offset(-5000f, -5000f), frame)
        assertOffset(-2500f, -500f, wide)
    }

    @Test
    fun `it goes back to where it was`() {
        val zoom = Zoom { 1f }
        zoom.toggle(Offset(900f, 900f), frame)
        assertEquals(2.5f, zoom.scale)
        zoom.change(0.01f, middle, Offset(40f, 40f), frame)
        assertFalse(zoom.isEnlarged)
        assertOffset(0f, 0f, zoom)
    }
}
