package hu.xtn.nova

import android.app.Application
import android.content.Context
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import hu.xtn.nova.media.PhotoFetcherFactory
import hu.xtn.nova.media.ViberPhotoKeyer
import java.io.IOException

class NovaApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(ViberPhotoKeyer)
            add(PhotoFetcherFactory { id -> (container.session.value ?: throw IOException("signed out")).media.photo(id) })
            add(if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory())
            add(VideoFrameDecoder.Factory())
        }
        .crossfade(true)
        .build()
}

val Context.container: AppContainer get() = (applicationContext as NovaApp).container
