package hu.xtn.nova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import hu.xtn.nova.data.TextSize

/** Draws the text in [content] in the size chosen for messages, on top of the font size of the phone. */
@Composable
fun ScaledText(size: TextSize, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * size.scale), content)
}
