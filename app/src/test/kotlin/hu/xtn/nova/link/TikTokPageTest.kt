package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TikTokPageTest {
    private val player = LinkPreview("https://www.tiktok.com/@a/video/1", site = "TikTok", player = "https://www.tiktok.com/player/v1/1")

    private fun page(data: String) = """<html><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">$data</script></html>"""

    @Test
    fun `reads the text, the author and the cover of the video`() {
        val data = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{"desc":"A wizard","author":{"nickname":"Zach"},"video":{"cover":"https://p16.tiktokcdn.com/c.jpg"}}}}}}"""
        val preview = player.withTikTokPage(page(data))
        assertEquals("A wizard", preview.title)
        assertEquals("Zach", preview.description)
        assertEquals("https://p16.tiktokcdn.com/c.jpg", preview.imageUrl)
        assertEquals(player.player, preview.player)
    }

    @Test
    fun `names the author when the video has no text`() {
        val data = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{"desc":"","author":{"nickname":"Zach"},"video":{"cover":"http://plain.jpg"}}}}}}"""
        val preview = player.withTikTokPage(page(data))
        assertEquals("Zach", preview.title)
        assertEquals("", preview.description)
        assertEquals("", preview.imageUrl)
    }

    @Test
    fun `keeps the preview when the page is something else`() {
        assertEquals(player, player.withTikTokPage("<html>blocked</html>"))
        assertEquals(player, player.withTikTokPage(page("not json")))
    }
}
