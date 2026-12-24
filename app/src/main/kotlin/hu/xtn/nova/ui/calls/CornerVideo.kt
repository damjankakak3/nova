package hu.xtn.nova.ui.calls

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlinx.coroutines.launch

private val Size = DpSize(104.dp, 162.dp)

/** Puts a small video into a corner of the screen, [margins] away from the edges. It can be dragged into any other corner. */
@Composable
fun CornerVideo(margins: PaddingValues, onClick: () -> Unit, video: @Composable (Modifier) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(margins)) {
        var isRight by rememberSaveable { mutableStateOf(true) }
        var isBottom by rememberSaveable { mutableStateOf(false) }
        val farthest by rememberUpdatedState(
            with(LocalDensity.current) { Offset(constraints.maxWidth - Size.width.toPx(), constraints.maxHeight - Size.height.toPx()) },
        )
        fun corner() = Offset(if (isRight) farthest.x else 0f, if (isBottom) farthest.y else 0f)
        val position = remember { Animatable(corner(), Offset.VectorConverter) }
        val scope = rememberCoroutineScope()

        fun settle() {
            isRight = position.value.x > farthest.x / 2
            isBottom = position.value.y > farthest.y / 2
            scope.launch { position.animateTo(corner()) }
        }

        LaunchedEffect(farthest) { position.animateTo(corner()) } // the margins change when the buttons come and go
        video(
            Modifier.offset { position.value.round() }.size(Size).clip(RoundedCornerShape(14.dp))
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = ::settle, onDragCancel = ::settle) { change, amount ->
                        change.consume()
                        scope.launch { position.snapTo(position.value + amount) }
                    }
                }
                .clickable(onClick = onClick),
        )
    }
