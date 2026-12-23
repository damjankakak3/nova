package hu.xtn.nova.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.container
import hu.xtn.nova.ui.navigation.MainScreen
import hu.xtn.nova.ui.signin.SignInScreen
import hu.xtn.nova.ui.theme.NovaTheme
import hu.xtn.nova.ui.theme.isDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            val session by container.session.collectAsStateWithLifecycle()
            val isDark = settings.isDark()
            LaunchedEffect(isDark) { drawBehindSystemBars(isDark) }
            NovaTheme(settings) {
                // A different account starts with a fresh navigation state.
                key(session) {
                    when (val current = session) {
                        null -> SignInScreen()
                        else -> CompositionLocalProvider(LocalSession provides current) { MainScreen() }
                    }
                }
            }
        }
    }

    private fun drawBehindSystemBars(isDark: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(style, style)
    }
}
