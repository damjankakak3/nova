package hu.xtn.nova.ui.conversation

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** The player of another site, which starts at once. Links in it open outside of Nova. */
@Composable
fun EmbeddedPlayer(address: String, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    var page by remember { mutableStateOf<WebView?>(null) }
    var fullScreen by remember { mutableStateOf<FullScreenView?>(null) }
    AndroidView(
        factory = { context ->
            playerPage(context, address, onLink = { runCatching { uriHandler.openUri(it) } }, onFullScreen = { fullScreen = it }).also { page = it }
        },
        modifier = modifier,
        onRelease = WebView::destroy,
    )
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page?.onPause() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { page?.onResume() }
    fullScreen?.let { shown ->
        Dialog(shown.callback::onCustomViewHidden, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            HideSystemBars()
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView({ shown.view.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize())
            }
        }
    }
}

private class FullScreenView(val view: View, val callback: WebChromeClient.CustomViewCallback)

@SuppressLint("SetJavaScriptEnabled") // these are players of well-known sites
private fun playerPage(context: Context, address: String, onLink: (String) -> Unit, onFullScreen: (FullScreenView?) -> Unit) = WebView(context).apply {
    // With the default the page would count as having no height, and the player with it.
    layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    setBackgroundColor(android.graphics.Color.BLACK)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.isForMainFrame && request.hasGesture()) onLink(request.url.toString())
            return request.isForMainFrame
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) = onFullScreen(FullScreenView(view, callback))
        override fun onHideCustomView() = onFullScreen(null)
    }
    // YouTube refuses to play for a page that does not say who it belongs to.
    loadDataWithBaseURL("https://${context.packageName}/", page(address), "text/html", "utf-8", null)
}

private fun page(address: String) = """
    <!DOCTYPE html>
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <style>html, body, iframe { margin: 0; border: 0; width: 100%; height: 100%; display: block; overflow: hidden; background: black }</style>
    <iframe src="${address.replace("&", "&amp;")}" allow="autoplay; encrypted-media; fullscreen; picture-in-picture" allowfullscreen
        referrerpolicy="strict-origin-when-cross-origin"></iframe>
""".trimIndent()

@Composable
private fun HideSystemBars() {
    val window = (LocalView.current.parent as DialogWindowProvider).window
    SideEffect {
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
