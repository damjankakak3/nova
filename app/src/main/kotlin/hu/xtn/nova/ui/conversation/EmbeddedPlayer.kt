package hu.xtn.nova.ui.conversation

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import hu.xtn.nova.ui.components.FullScreen

/** The player of another site, which starts at once. Links in it open outside of Nova. */
@Composable
fun EmbeddedPlayer(address: String, isWide: Boolean, modifier: Modifier = Modifier) {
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
    fullScreen?.let { FullScreenPlayer(it, isWide) }
}

/** Covers the whole app with the view that the player's page has made for this. */
@Composable
private fun FullScreenPlayer(shown: FullScreenView, isWide: Boolean) {
    val activity = LocalActivity.current ?: return
    val listItem = LocalPinnableContainer.current
    BackHandler { shown.callback.onCustomViewHidden() }
    FullScreen(true)
    DisposableEffect(shown) {
        val decor = activity.window.decorView as ViewGroup
        val orientation = activity.requestedOrientation
        // Turning the phone may move the message out of the list's view, which would end the player.
        val pin = listItem?.pin()
        shown.view.setBackgroundColor(Color.BLACK)
        decor.addView(shown.view, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (isWide) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            decor.removeView(shown.view)
            activity.requestedOrientation = orientation
            pin?.release()
        }
    }
}

private class FullScreenView(val view: View, val callback: WebChromeClient.CustomViewCallback)

@SuppressLint("SetJavaScriptEnabled") // these are players of well-known sites
private fun playerPage(context: Context, address: String, onLink: (String) -> Unit, onFullScreen: (FullScreenView?) -> Unit) = WebView(context).apply {
    // With the default the page would count as having no height, and the player with it.
    layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    setBackgroundColor(Color.BLACK)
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
