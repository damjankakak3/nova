package hu.xtn.nova.link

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

/**
 * Asks well-known sites what the links in messages lead to, and keeps the answer with the message. Other sites are never
 * asked: the sender could own them, and would learn this phone's address and when the message was read.
 */
class LinkPreviews(private val database: NovaDatabase, private val settings: SettingsStore) {
    private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    /** Links that need no second try until the next start. */
    private val asked = ConcurrentHashMap.newKeySet<HttpUrl>()

    suspend fun load(message: Message) {
        val content = message.content as? MessageContent.Text ?: return
        if (!settings.settings.value.showsLinkPreviews || content.link?.site.orEmpty().isNotEmpty()) return
        val (site, link) = LinkSite.find(content.text) ?: return
        val preview = ask(site, link) ?: return
        database.withTransaction {
            val current = database.messages().find(message.id)?.content as? MessageContent.Text
            if (current?.text == content.text) database.messages().updateContent(message.id, current.copy(link = preview))
        }
    }

    private suspend fun ask(site: LinkSite, link: HttpUrl): LinkPreview? = withContext(Dispatchers.IO) {
        if (link in asked) return@withContext null
        try {
            http.newCall(Request.Builder().url(site.descriptionOf(link)).build()).execute().use { response ->
                // Private and deleted pages are refused.
                val preview = if (response.isSuccessful) site.read(link, response.body!!.string()) else null
                if (preview == null) asked += link
                preview
            }
        } catch (failure: IOException) {
            Log.i("Nova", "no answer from ${site.title}: $failure")
            null
        } catch (failure: IllegalArgumentException) {
            Log.w("Nova", "${site.title} answered something else", failure)
            asked += link
            null
        }
    }
}
