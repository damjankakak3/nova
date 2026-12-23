package hu.xtn.nova.ui.components

import android.view.ContextThemeWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.emoji2.emojipicker.EmojiPickerView

/** Every emoji that the phone can show, by category. */
@Composable
fun EmojiPicker(modifier: Modifier = Modifier, onPick: (emoji: String) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val theme = if (isDark) android.R.style.Theme_DeviceDefault else android.R.style.Theme_DeviceDefault_Light
    AndroidView(
        { context -> EmojiPickerView(ContextThemeWrapper(context, theme)).apply { setOnEmojiPickedListener { pick(it.emoji) } } },
        modifier.nestedScroll(rememberNestedScrollInteropConnection()),
    )
}
