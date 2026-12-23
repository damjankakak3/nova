package hu.xtn.nova.ui.components

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class FormattedTextTest {
    /** The shown text, with each range in the order it was closed. */
    private fun shown(source: String) = formatted(source).run { text to ranges.map { "${it.format} ${text.substring(it.start, it.end)}" } }

    @Test
    fun `marks around words become formats`() {
        assertEquals("Italic" to listOf("ITALIC Italic"), shown("_Italic_"))
        assertEquals("a bold word, struck" to listOf("BOLD bold word", "STRIKETHROUGH struck"), shown("a *bold word*, ~struck~"))
        assertEquals("val a_b = 1" to listOf("MONOSPACE val a_b = 1"), shown("```val a_b = 1```"))
        assertEquals("both" to listOf("ITALIC both", "BOLD both"), shown("*_both_*"))
        assertEquals("\uD83D\uDE00" to listOf("BOLD \uD83D\uDE00"), shown("*\uD83D\uDE00*"))
    }

    @Test
    fun `other uses of the same characters stay`() {
        val texts = listOf(
            "snake_case_name", "5*3*2", "2 * 3 * 4", "https://example.com/_a_/b_c_", "*", "**", "_ _", "```", "``````",
            "*not\nclosed*", "~ 5 km ~", "*open", "a*_*b",
        )
        for (text in texts) assertEquals(text to emptyList<String>(), shown(text))
    }

    @Test
    fun `positions follow the text`() {
        val text = formatted("*Hi* @Anna")
        assertEquals("Hi @Anna", text.text)
        assertEquals(text.text.indexOf('@'), text.shifted("*Hi* @Anna".indexOf('@')))
    }
}
