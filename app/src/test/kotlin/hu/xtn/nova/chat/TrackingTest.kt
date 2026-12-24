package hu.xtn.nova.chat

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class TrackingTest {
    private fun assertCleaned(expected: String, text: String) {
        assertEquals(expected, withoutTracking(text))
        assertEquals(expected, withoutTracking(expected))
    }

    @Test
    fun `links lose what follows people around`() {
        assertCleaned("https://a.hu/cikk", "https://a.hu/cikk?utm_source=fb&utm_medium=social&fbclid=IwAR0x")
        assertCleaned("https://a.hu/?id=5&page=2#top", "https://a.hu/?id=5&fbclid=x&page=2#top")
        assertCleaned("https://www.youtube.com/watch?v=abc&t=42", "https://www.youtube.com/watch?v=abc&si=Zz9&t=42")
        assertCleaned("https://x.com/nasa/status/1", "https://x.com/nasa/status/1?s=20&t=AbC")
    }

    @Test
    fun `the text around a link stays`() {
        assertCleaned("Nézd (https://a.hu/b)! És ez: https://c.hu", "Nézd (https://a.hu/b?fbclid=x)! És ez: https://c.hu?utm_id=1")
    }

    @Test
    fun `everything else is left alone`() {
        for (text in listOf("Mi?utm_source=1", "https://a.hu/?s=20&t=5", "https://a.hu/?q=fbclid&next=/x?y", "https://notyoutube.com/?si=1", "https://a.hu/?")) {
            assertCleaned(text, text)
        }
    }
}
