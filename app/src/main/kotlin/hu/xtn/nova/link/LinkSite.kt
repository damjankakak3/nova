package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Sites that describe their pages to other apps, in the format that is called oEmbed. */
enum class LinkSite(
    val title: String,
    private val hosts: List<String>,
    private val descriptions: String,
    private val playerHost: String? = null,
    private val playerOptions: Map<String, String> = emptyMap(),
    /** The player shows a cover and buttons rather than a video. */
    private val isAudio: Boolean = false,
) {
    YOUTUBE(
        "YouTube", listOf("youtube.com", "youtu.be"), "https://www.youtube.com/oembed?format=json",
        "www.youtube.com", mapOf("autoplay" to "1", "playsinline" to "1"),
    ),
    VIMEO("Vimeo", listOf("vimeo.com"), "https://vimeo.com/api/oembed.json", "player.vimeo.com", mapOf("autoplay" to "1", "dnt" to "1")),
    TIKTOK("TikTok", listOf("tiktok.com"), "https://www.tiktok.com/oembed", "www.tiktok.com", mapOf("autoplay" to "1", "muted" to "0")),
    SPOTIFY("Spotify", listOf("open.spotify.com"), "https://open.spotify.com/oembed", "open.spotify.com", isAudio = true),
    SOUNDCLOUD(
        "SoundCloud", listOf("soundcloud.com"), "https://soundcloud.com/oembed?format=json",
        "w.soundcloud.com", mapOf("auto_play" to "true"), isAudio = true,
    ),
    DEEZER("Deezer", listOf("deezer.com"), "https://api.deezer.com/oembed", "widget.deezer.com", mapOf("autoplay" to "true"), isAudio = true),
    X("X", listOf("x.com", "twitter.com"), "https://publish.x.com/oembed?omit_script=1&dnt=1"),
    BLUESKY("Bluesky", listOf("bsky.app"), "https://embed.bsky.app/oembed"),
    REDDIT("Reddit", listOf("reddit.com"), "https://www.reddit.com/oembed"),
    ;

    /** Where the site describes [link]. */
    fun descriptionOf(link: HttpUrl): HttpUrl = descriptions.toHttpUrl().newBuilder().addQueryParameter("url", link.toString()).build()

    /** What the [description] of [link] says, or null if that is nothing worth showing. */
    fun read(link: HttpUrl, description: String): LinkPreview? {
        val fields = Json.parseToJsonElement(description).jsonObject
        val html = fields.text("html")
        val player = PlayerAddress.find(html)?.let { player(unescaped(it.groupValues[1])) }.orEmpty()
        val author = fields.text("author_name")
        val title = fields.text("title")
        val post = Paragraph.find(html)?.let { plain(it.groupValues[1]) }.orEmpty()
        val preview = LinkPreview(
            url = link.toString(),
            title = title.ifEmpty { author },
            description = if (title.isEmpty()) post else author,
            imageUrl = picture(link, fields.text("thumbnail_url")),
            site = this.title,
            player = player,
            playerRatio = if (player.isEmpty()) 0f else ratio(link, fields),
        )
        return preview.takeIf { it.title.isNotEmpty() || it.description.isNotEmpty() || it.imageUrl.isNotEmpty() || it.player.isNotEmpty() }
    }

    private fun player(address: String): String? {
        val url = address.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == playerHost } ?: return null
        val builder = url.newBuilder()
        for ((name, value) in playerOptions) builder.setQueryParameter(name, value)
        // The same player, but it does not recognize the viewer.
        if (this == YOUTUBE) builder.host("www.youtube-nocookie.com")
        return builder.build().toString()
    }

    private fun picture(link: HttpUrl, address: String): String = when {
        !address.startsWith("https://") -> ""
        // The usual one has black bars around portrait videos.
        isShort(link) -> address.replace("/hqdefault.jpg", "/oar2.jpg")
        else -> address
    }

    private fun isShort(link: HttpUrl) = this == YOUTUBE && link.pathSegments.first() == "shorts"

    private fun ratio(link: HttpUrl, fields: JsonObject): Float {
        val width = fields.text("width").toFloatOrNull() ?: 0f
        val height = fields.text("height").toFloatOrNull() ?: 0f
        return when {
            isAudio -> AUDIO_RATIO
            isShort(link) -> 9 / 16f
            this == YOUTUBE -> 16 / 9f
            width > 0 && height > 0 -> (width / height).coerceIn(9 / 16f, 2f)
            else -> 16 / 9f
        }
    }

    companion object {
        private const val AUDIO_RATIO = 1.75f
        private val Link = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
        private val PlayerAddress = Regex("""<iframe[^>]*\ssrc="([^"]+)"""")
        private val Paragraph = Regex("""<p\b[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)

        /** The first link in [text] that leads to one of these sites. */
        fun find(text: String): Pair<LinkSite, HttpUrl>? = Link.findAll(text).firstNotNullOfOrNull { match ->
            val link = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'').toHttpUrlOrNull()
            // The front page of a site is not worth a preview.
            if (link == null || link.encodedPath == "/") null else entries.firstOrNull { it.has(link.host) }?.let { it to link }
        }
    }

    private fun has(host: String) = hosts.any { host == it || host.endsWith(".$it") }
}

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content?.trim().orEmpty()

private fun plain(html: String) = unescaped(html.replace(Regex("<br ?/?>"), "\n").replace(Regex("<[^>]+>"), "")).trim()

private fun unescaped(html: String) = html.replace(Regex("&#(\\d{1,6});")) { String(Character.toChars(it.groupValues[1].toInt())) }
    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&nbsp;", " ").replace("&mdash;", "\u2014").replace("&amp;", "&")
