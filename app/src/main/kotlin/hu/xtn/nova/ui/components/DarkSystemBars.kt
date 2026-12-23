package hu.xtn.nova.ui.components

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.view.WindowCompat

/** Keeps the icons of the system bars light while a black screen is shown. */
@Composable
fun DarkSystemBars() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val hadDarkStatusIcons = bars.isAppearanceLightStatusBars
        val hadDarkNavigationIcons = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = hadDarkStatusIcons
            bars.isAppearanceLightNavigationBars = hadDarkNavigationIcons
        }
    }
}
