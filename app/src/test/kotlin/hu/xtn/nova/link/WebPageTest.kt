package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import kotlin.test.assertEquals
import kotlin.test.assertNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

class WebPageTest {
    private val link = "https://www.example.com/news/1".toHttpUrl()

    @Test
    fun `reads what a page says about itself`() {
        val html = """<html><head><title>Other</title><META content='It&#x27;s &quot;new&quot;' property='og:title'/>
            <meta name="description" content="Short"><meta property="og:image" content="/a.jpg?b=1&amp;c=2">
            <meta property="og:image" content="/second.jpg"><meta property="og:site_name" content="Example"></head>"""
        assertEquals(
            LinkPreview(link.toString(), "It's \"new\"", "Short", "https://www.example.com/a.jpg?b=1&c=2", "Example"),
            readPage(link, html),
        )
    }

    @Test
    fun `falls back to the title and the address`() {
        assertEquals(LinkPreview(link.toString(), "A & B", site = "example.com"), readPage(link, "<title lang='en'>\n A &amp; B </title>"))
        assertNull(readPage(link, "<p>nothing</p>"))
    }

    @Test
    fun `finds links without the marks after them`() =
        assertEquals(listOf("https://a.example/b", "http://c.example/"), linksIn("(https://a.example/b), http://c.example! https://").map { it.toString() }.toList())
}
