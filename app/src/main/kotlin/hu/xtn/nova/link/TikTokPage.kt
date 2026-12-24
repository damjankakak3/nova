package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val PageData = Regex("""<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

/** TikTok tells other apps only how to play a video. Its own [page] says what the video is about and has its cover. */
fun LinkPreview.withTikTokPage(page: String): LinkPreview {
    val data = PageData.find(page)?.groupValues?.get(1) ?: return this
    val video = (runCatching { Json.parseToJsonElement(data) }.getOrNull() as? JsonObject)
        ?.child("__DEFAULT_SCOPE__")?.child("webapp.video-detail")?.child("itemInfo")?.child("itemStruct") ?: return this
    val text = video.text("desc")
    val author = video.child("author")?.text("nickname").orEmpty()
    val cover = video.child("video")?.text("cover").orEmpty().takeIf { it.startsWith("https://") }.orEmpty()
    return copy(
        title = title.ifEmpty { text.ifEmpty { author } },
        description = description.ifEmpty { if (text.isEmpty()) "" else author },
        imageUrl = imageUrl.ifEmpty { cover },
    )
}

private fun JsonObject.child(name: String) = get(name) as? JsonObject
