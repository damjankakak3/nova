package hu.xtn.nova.media

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import hu.xtn.nova.protocol.media.PhotoOwner
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

/** The photo of a person or a group, for use as the model of an image. */
data class ViberPhoto(val id: String, val owner: PhotoOwner = PhotoOwner.PERSON)

/** Lets Coil load a [ViberPhoto], which takes a signed-in account. */
class PhotoFetcherFactory(private val load: suspend (ViberPhoto) -> File) : Fetcher.Factory<ViberPhoto> {
    override fun create(data: ViberPhoto, options: Options, imageLoader: ImageLoader) = Fetcher {
        val source = ImageSource(load(data).toOkioPath(), FileSystem.SYSTEM)
        SourceFetchResult(source, mimeType = "image/jpeg", DataSource.DISK)
    }
}

object ViberPhotoKeyer : Keyer<ViberPhoto> {
    override fun key(data: ViberPhoto, options: Options) = data.id
}
