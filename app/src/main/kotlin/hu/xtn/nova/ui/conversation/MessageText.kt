package hu.xtn.nova.ui.conversation

import android.util.Patterns
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import hu.xtn.nova.protocol.chat.Mention
import hu.xtn.nova.ui.components.TextFormat
import hu.xtn.nova.ui.components.formatted

/** A message's text with its formats, links and mentions, and a [footer] that shares the last line if there is room. */
@Composable
fun MessageText(text: String, mentions: List<Mention>, modifier: Modifier = Modifier, footer: @Composable () -> Unit) {
    val accent = MaterialTheme.colorScheme.tertiary
    val annotated = remember(text, mentions, accent) { annotate(text, mentions, accent) }
    val result = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            Text(annotated, style = MaterialTheme.typography.bodyLarge, onTextLayout = { result[0] = it })
            footer()
        },
        modifier,
    ) { (textMeasurable, footerMeasurable), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val body = textMeasurable.measure(loose)
        val end = footerMeasurable.measure(loose)
        val gap = 8.dp.roundToPx()
        val lastLineWidth = result[0]?.run { getLineRight(lineCount - 1).toInt() } ?: body.width
        val fitsInLine = lastLineWidth + gap + end.width <= constraints.maxWidth
        val width = if (fitsInLine) maxOf(body.width, lastLineWidth + gap + end.width) else maxOf(body.width, end.width)
        val height = if (fitsInLine) maxOf(body.height, end.height) else body.height + end.height
        layout(maxOf(width, constraints.minWidth), height) {
            body.place(0, 0)
            end.place(maxOf(width, constraints.minWidth) - end.width, height - end.height)
        }
    }
}

private fun annotate(source: String, mentions: List<Mention>, accent: Color): AnnotatedString {
    val formatted = formatted(source)
    val text = formatted.text
    val builder = AnnotatedString.Builder(text)
    formatted.ranges.forEach { builder.addStyle(it.format.style, it.start, it.end) }
    val linkStyle = TextLinkStyles(SpanStyle(accent, textDecoration = TextDecoration.Underline))
    fun link(pattern: java.util.regex.Pattern, address: (String) -> String?) {
        val matcher = pattern.matcher(text)
        while (matcher.find()) {
            val target = address(matcher.group()) ?: continue
            builder.addLink(LinkAnnotation.Url(target, linkStyle), matcher.start(), matcher.end())
        }
    }
    link(Patterns.WEB_URL) { found ->
        when {
            found.startsWith("http://", ignoreCase = true) || found.startsWith("https://", ignoreCase = true) -> found
            found.startsWith("www.", ignoreCase = true) || '/' in found -> "https://$found"
            else -> null // too often just a missing space between sentences
        }
    }
    link(Patterns.EMAIL_ADDRESS) { "mailto:$it" }
    link(PhonePattern) { "tel:" + it.filter { c -> c.isDigit() || c == '+' } }
    mentions.filter { it.start in 0..<it.end && it.end <= source.length }.forEach {
        builder.addStyle(SpanStyle(accent, fontWeight = FontWeight.Medium), formatted.shifted(it.start), formatted.shifted(it.end))
    }
    return builder.toAnnotatedString()
}

private val TextFormat.style: SpanStyle
    get() = when (this) {
        TextFormat.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
        TextFormat.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
        TextFormat.STRIKETHROUGH -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        TextFormat.MONOSPACE -> SpanStyle(fontFamily = FontFamily.Monospace)
    }

/** Only numbers in international format, as others are often something else. */
private val PhonePattern = java.util.regex.Pattern.compile("(?<![\\w+])\\+\\d(?:[ /()-]{0,2}\\d){7,13}(?!\\w)")

/** Whether a message consists of a few emoji only, which are then shown large. */
fun isShortEmoji(text: String): Boolean {
    if (text.isEmpty() || text.length > 24 || text.any { it.isLetterOrDigit() && it.code < 0x2000 }) return false
    val iterator = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
    var count = 0
    while (iterator.next() != java.text.BreakIterator.DONE) count++
    return count <= 3 && text.codePoints().allMatch { it == 0x200D || it in 0xFE00..0xFE0F || it in EmojiRanges }
}

private object EmojiRanges {
    private val ranges = listOf(0x1F000..0x1FAFF, 0x2600..0x27BF, 0x2190..0x21FF, 0x2300..0x23FF, 0x2B00..0x2BFF, 0xE0020..0xE007F)
    operator fun contains(codePoint: Int) = ranges.any { codePoint in it }
}
