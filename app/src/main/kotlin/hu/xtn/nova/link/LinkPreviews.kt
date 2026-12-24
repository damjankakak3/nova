package hu.xtn.nova.link

import android.graphics.BitmapFactory
import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.protocol.chat.LinkPreview
import hu.xtn.nova.protocol.chat.MessageContent
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** For previews and pictures from all over the web. Many sites refuse what does not look like a browser. */
val webClient: OkHttpClient = OkHttpClient.Builder()
    .callTimeout(30, TimeUnit.SECONDS)
    .addInterceptor { it.proceed(it.request().newBuilder().header("User-Agent", "Mozilla/5.0 (compatible; Nova)").build()) }
    .build()

/**
 * Asks sites what the links in messages lead to, and keeps the answer with the message. For links from others only
 * [well-known sites][LinkSite] are asked: the sender could own any other, and would learn this phone's address and when
 * the message was read.
 */
class LinkPreviews(private val database: NovaDatabase, private val settings: SettingsStore) {
    /** Links that need no second try until the next start. */
    private val asked = ConcurrentHashMap.newKeySet<HttpUrl>()

    suspend fun load(message: Message) {
        val content = message.content as? MessageContent.Text ?: return
        if (!settings.settings.value.showsLinkPreviews || content.link?.site.orEmpty().isNotEmpty()) return
        val known = LinkSite.find(content.text)
        val preview = if (known != null) {
            val (site, link) = known
            val preview = ask(link, site.descriptionOf(link)) { site.read(link, it.body!!.string()) }
            if (site == LinkSite.TIKTOK && preview != null && preview.imageUrl.isEmpty()) {
                ask(link, link) { preview.withTikTokPage(it.peekBody(LONGEST_PAGE).string()) } ?: preview
            } else preview
        } else {
            val link = linksIn(content.text).firstOrNull()
            if (link == null || message.senderId != null || content.link != null) return
            ask(link, link) { read(link, it) }
        }
        if (preview == null) return
        database.withTransaction {
            val current = database.messages().find(message.id)?.content as? MessageContent.Text
            if (current?.text == content.text) database.messages().updateContent(message.id, current.copy(link = preview))
        }
    }

    private suspend fun ask(link: HttpUrl, address: HttpUrl, read: (Response) -> LinkPreview?): LinkPreview? = withContext(Dispatchers.IO) {
        if (link in asked) return@withContext null
        try {
            // Private and deleted pages are refused.
            val preview = webClient.newCall(Request.Builder().url(address).build()).execute().use { if (it.isSuccessful) read(it) else null }
            if (preview == null) asked += link
            preview
        } catch (failure: IOException) {
            Log.i("Nova", "no answer from ${address.host}: $failure")
            null
        } catch (failure: IllegalArgumentException) {
            Log.w("Nova", "${address.host} answered something else", failure)
            asked += link
            null
        }
    }

    private fun read(link: HttpUrl, response: Response): LinkPreview? {
        val type = response.body!!.contentType()
        return when {
            type?.type == "image" && link.isHttps -> {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                response.peekBody(START_OF_PICTURE).bytes().let { BitmapFactory.decodeByteArray(it, 0, it.size, size) }
                val ratio = if (size.outWidth > 0 && size.outHeight > 0) size.outWidth.toFloat() / size.outHeight else 0f
                LinkPreview(link.toString(), imageUrl = link.toString(), site = link.host.removePrefix("www."), ratio = ratio)
            }
            type?.subtype == "html" -> readPage(link, response.peekBody(LONGEST_PAGE).string())
            else -> null
        }
    }

    private companion object {
        /** Google Play describes itself only after the first megabyte. */
        const val LONGEST_PAGE = 2 * 1024 * 1024L

        /** Enough to tell how large a picture is. */
        const val START_OF_PICTURE = 256 * 1024L
    }
}
