package hu.xtn.nova.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
        if (savedInstanceState == null) appIntent = AppIntent.of(intent)
        setContent {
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
                            CompositionLocalProvider(LocalSession provides current) { MainScreen(appIntent) { appIntent = it } }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.session.value?.client?.wakeUp()
    }

    private fun drawBehindSystemBars(isDark: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(style, style)
    }
}
