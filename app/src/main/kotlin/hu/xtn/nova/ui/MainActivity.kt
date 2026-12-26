package hu.xtn.nova.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.container
import hu.xtn.nova.ui.navigation.MainScreen
import hu.xtn.nova.ui.signin.SignInScreen
import hu.xtn.nova.ui.theme.NovaTheme
import hu.xtn.nova.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private var appIntent by mutableStateOf<AppIntent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        appIntent = AppIntent.of(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) appIntent = AppIntent.of(intent)?.takeIf { idOf(it) != getPreferences(MODE_PRIVATE).getString(HANDLED, null) }
        setContent {
            KeepInsetsUpToDate()
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            val session by container.session.collectAsStateWithLifecycle()
            val isDark = settings.isDark()
            LaunchedEffect(isDark) { drawBehindSystemBars(isDark) }
            LaunchedEffect(settings.hidesContent) {
                if (settings.hidesContent) window.addFlags(FLAG_SECURE) else window.clearFlags(FLAG_SECURE)
            }
            NovaTheme(settings) {
                // A different account starts with a fresh navigation state.
                key(session) {
                    when (val current = session) {
                        null -> SignInScreen()
                        else -> LockGate(settings.lock) {
                            CompositionLocalProvider(LocalSession provides current) { MainScreen(appIntent, ::onIntent) }
                        }
                    }
                }
            }
        }
    }

    private fun onIntent(next: AppIntent?) {
        appIntent?.takeIf { it == AppIntent.of(intent) }?.let { getPreferences(MODE_PRIVATE).edit { putString(HANDLED, idOf(it)) } }
        appIntent = next
    }

    /** Android opens a window again with what it was first opened for, even after an update or from the recent apps. */
    private fun idOf(intent: AppIntent) = "$taskId ${intent.hashCode()}"

    private fun drawBehindSystemBars(isDark: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(style, style)
    }

    private companion object {
        const val HANDLED = "handled"
    }
}

/**
 * Compose stops listening for insets while nothing on the screen uses them. If that happens while the system bars slide away, as in
 * the media viewer, it never hears that they are done and ignores all later changes: the app would stay below the status bar until
 * it is restarted. One user that is always there keeps it listening.
 */
@Suppress("UNUSED_EXPRESSION") // asking for the insets is what counts as using them
@Composable
private fun KeepInsetsUpToDate() {
    WindowInsets.systemBars
}
