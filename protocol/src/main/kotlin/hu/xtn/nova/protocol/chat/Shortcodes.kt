package hu.xtn.nova.protocol.chat

/** Emoji that Viber sends as words in brackets, such as "(smiley)", because they are older than those of Unicode. */
internal object Shortcodes {
    /** The full path, as the name of this class is another one in a release build. */
    private const val FILE = "/hu/xtn/nova/protocol/chat/shortcodes.txt"
    private val WORD = Regex("""\((\S{1,20}?)\)""")
    private val emoji: Map<String, String> by lazy {
        checkNotNull(javaClass.getResourceAsStream(FILE)).bufferedReader().useLines { lines ->
            lines.filter(String::isNotBlank).associate { it.substringBefore(' ') to it.substringAfter(' ') }
        }
    }

    fun replace(text: String): String = replace(text, emptyList()).first

    /** Moves the [mentions] along with the text around them. */
    fun replace(text: String, mentions: List<Mention>): Pair<String, List<Mention>> {
        val found = WORD.findAll(text).filter { it.groupValues[1] in emoji }.toList()
        if (found.isEmpty()) return text to mentions
        fun moved(position: Int) = position - found.filter { it.range.last < position }.sumOf { it.value.length - emoji.getValue(it.groupValues[1]).length }
        val replaced = WORD.replace(text) { emoji[it.groupValues[1]] ?: it.value }
        return replaced to mentions.map { it.copy(start = moved(it.start), end = moved(it.end)) }
    }
}
