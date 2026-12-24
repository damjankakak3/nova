package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class LinkSiteTest {
    private fun read(link: String, description: String): LinkPreview? = LinkSite.find(link)!!.let { (site, url) -> site.read(url, description) }

    @Test
    fun `finds the first link to a known site`() {
        val (site, link) = LinkSite.find("nézd: https://example.com/a és (https://m.youtube.com/watch?v=abc&t=4), https://x.com/a/status/1")!!
        assertEquals(LinkSite.YOUTUBE, site)
        assertEquals("https://m.youtube.com/watch?v=abc&t=4", link.toString())
        assertEquals("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fm.youtube.com%2Fwatch%3Fv%3Dabc%26t%3D4", site.descriptionOf(link).toString())
    }

    @Test
    fun `leaves other links alone`() {
        for (text in listOf("https://example.com/youtube.com/a", "https://notyoutube.com/watch", "https://youtube.com.evil.example/a", "https://youtube.com", "youtube")) {
            assertNull(LinkSite.find(text), text)
        }
    }

    @Test
    fun `reads videos with their player`() {
        val description = """{"title":"A & B","author_name":"C","type":"video","height":113,"width":200,"thumbnail_url":"https://i.ytimg.com/vi/abc/hqdefault.jpg",
            "html":"<iframe width=\"200\" src=\"https://www.youtube.com/embed/abc?start=42&amp;feature=oembed\" allowfullscreen></iframe>"}"""
        assertEquals(
            LinkPreview(
                "https://youtu.be/abc?t=42", "A & B", "C", "https://i.ytimg.com/vi/abc/hqdefault.jpg", "YouTube",
                "https://www.youtube-nocookie.com/embed/abc?start=42&feature=oembed&autoplay=1&playsinline=1", 16 / 9f,
            ),
            read("https://youtu.be/abc?t=42", description),
        )
        val short = read("https://www.youtube.com/shorts/abc", description)!!
        assertEquals(9 / 16f, short.playerRatio)
        assertEquals("https://i.ytimg.com/vi/abc/oar2.jpg", short.imageUrl)
    }

    @Test
    fun `accepts no player of somebody else`() {
        val description = """{"title":"A","html":"<iframe src=\"https://evil.example/embed/abc\"></iframe>"}"""
        assertEquals("", read("https://vimeo.com/1", description)!!.player)
    }

    @Test
    fun `reads what posts say`() {
        val description = """{"author_name":"jack","title":null,"width":550,
            "html":"<blockquote><p lang=\"en\">one &amp; <a href=\"https://t.co/a\">two</a><br>it&#39;s</p>&mdash; jack</blockquote>"}"""
        assertEquals(
            LinkPreview("https://x.com/jack/status/20", "jack", "one & two\nit's", site = "X"),
            read("https://x.com/jack/status/20", description),
        )
    }

    @Test
    fun `shows nothing if there is nothing to tell`() = assertNull(read("https://x.com/jack", """{"html":"<a href=\"a\"></a>"}"""))
}
