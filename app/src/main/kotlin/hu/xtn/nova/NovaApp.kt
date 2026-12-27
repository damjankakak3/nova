package hu.xtn.nova

import android.app.Application
import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import hu.xtn.nova.link.webClient
import hu.xtn.nova.media.PhotoFetcherFactory
import hu.xtn.nova.media.ViberPhotoKeyer
import hu.xtn.nova.notification.ConnectionService
import java.io.IOException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class NovaApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        val isWanted = combine(container.session, container.settings.settings) { session, settings -> session != null && settings.staysConnected && settings.isConnected }
        MainScope().launch { isWanted.distinctUntilChanged().collect { ConnectionService.update(this@NovaApp, it) } }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(webClient))
            add(ViberPhotoKeyer)
            add(PhotoFetcherFactory { photo -> (container.session.value ?: throw IOException("signed out")).media.photo(photo) })
            add(if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
            add(VideoFrameDecoder.Factory())
        }
        .crossfade(true)
        .build()
}

val Context.container: AppContainer get() = (applicationContext as NovaApp).container
