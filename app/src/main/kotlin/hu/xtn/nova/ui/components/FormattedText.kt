package hu.xtn.nova.ui.components

/** The styles that Viber's users type as *bold*, _italic_, ~struck through~ and ```monospaced```. */
enum class TextFormat(val mark: String) {
    BOLD("*"),
    ITALIC("_"),
    STRIKETHROUGH("~"),
    MONOSPACE("```"),
}

class FormattedRange(val format: TextFormat, val start: Int, val end: Int)

/** A text as it is shown, without the marks that format it. */
class FormattedText(val text: String, val ranges: List<FormattedRange>, private val removed: List<Int>) {
    /** Where the character at [index] of the original is now. */
    fun shifted(index: Int): Int = index - removed.count { it < index }
}

/**
 * Reads the marks in [source]. A mark counts only around whole words on one line, so that names like snake_case,
 * links and calculations stay as they are. Monospaced text may have several lines and no other formats.
 */
fun formatted(source: String): FormattedText {
    val found = mutableListOf<FormattedRange>()
    val open = ArrayDeque<Pair<TextFormat, Int>>()
    var index = 0
    while (index < source.length) {
        val format = TextFormat.entries.find { source.startsWith(it.mark, index) }
        if (source[index] == '\n') open.clear()
        if (format == TextFormat.MONOSPACE) {
            val end = source.indexOf(format.mark, index + 3)
            if (end > index + 3) {
                found += FormattedRange(format, index, end)
                index = end
            }
            index += 3
            continue
        }
        if (format != null) {
            val start = open.lastOrNull { it.first == format }?.second
            if (start != null && source.closesAt(index, start)) {
                found += FormattedRange(format, start, index)
                while (open.last().second >= start) if (open.removeLast().second == start) break
            } else if (source.opensAt(index, isNested = open.lastOrNull()?.second == index - 1)) {
                open.addLast(format to index)
            }
        }
        index++
    }
    if (found.isEmpty()) return FormattedText(source, emptyList(), emptyList())
    val removed = found.flatMap { range -> range.format.mark.indices.flatMap { listOf(range.start + it, range.end + it) } }.sorted()
    val marks = removed.toHashSet()
    val text = source.filterIndexed { position, _ -> position !in marks }
    val shown = FormattedText(text, emptyList(), removed)
    return FormattedText(text, found.map { FormattedRange(it.format, shown.shifted(it.start), shown.shifted(it.end)) }, removed)
}

private fun String.opensAt(index: Int, isNested: Boolean): Boolean {
    val before = getOrNull(index - 1)
    val after = getOrNull(index + 1)
    return after != null && !after.isWhitespace() && (before == null || isNested || before.isWhitespace() || before in "([{\"'")
}

private fun String.closesAt(index: Int, start: Int): Boolean =
    getOrNull(index + 1)?.isLetterOrDigit() != true && !this[index - 1].isWhitespace() &&
        (start + 1..<index).any { this[it].isLetterOrDigit() || this[it].isSurrogate() }
