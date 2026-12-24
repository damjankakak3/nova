package hu.xtn.nova.link

import hu.xtn.nova.protocol.chat.LinkPreview
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val Link = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
private val Meta = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
private val Attribute = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
private val Title = Regex("<title\\b[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val CharacterCode = Regex("&#(x?)([0-9a-f]{1,5});", RegexOption.IGNORE_CASE)

fun linksIn(text: String): Sequence<HttpUrl> =
    Link.findAll(text).mapNotNull { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'').toHttpUrlOrNull() }

/** What the page at [link] says about itself to other apps, in the format that is called Open Graph. */
fun readPage(link: HttpUrl, html: String): LinkPreview? {
    val fields = Meta.findAll(html).toList().asReversed().associate { tag ->
        val attributes = Attribute.findAll(tag.value).associate { it.groupValues[1].lowercase() to unescaped(it.groupValues[2] + it.groupValues[3]) }
        (attributes["property"] ?: attributes["name"]).orEmpty().lowercase() to attributes["content"].orEmpty().trim()
    }
    fun field(name: String) = fields["og:$name"].orEmpty()
    val title = field("title").ifEmpty { Title.find(html)?.let { plain(it.groupValues[1]) }.orEmpty() }
    val image = field("image").takeIf { it.isNotEmpty() }?.let(link::resolve)?.takeIf { it.isHttps }
    if (title.isEmpty() && image == null) return null
    return LinkPreview(
        link.toString(), title, field("description").ifEmpty { fields["description"].orEmpty() },
        image?.toString().orEmpty(), site = field("site_name").ifEmpty { link.host.removePrefix("www.") },
    )
}

internal fun plain(html: String) = unescaped(html.replace(Regex("<br ?/?>"), "\n").replace(Regex("<[^>]+>"), "")).trim()

internal fun unescaped(html: String) =
    html.replace(CharacterCode) { code -> String(Character.toChars(code.groupValues[2].toInt(if (code.groupValues[1].isEmpty()) 10 else 16))) }
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&nbsp;", " ").replace("&mdash;", "\u2014").replace("&ndash;", "\u2013").replace("&amp;", "&")
