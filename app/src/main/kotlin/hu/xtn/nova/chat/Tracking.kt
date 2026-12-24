package hu.xtn.nova.chat

private val LinkWithQuery = Regex("""https?://[^\s?#]+\?[^\s#]+""", RegexOption.IGNORE_CASE)
private const val CLOSING_MARKS = ".,;:!?)]}>'\""

private val Trackers = setOf(
    "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid", "igsh", "igshid", "mibextid",
    "mc_cid", "mc_eid", "mkt_tok", "_hsenc", "_hsmi", "vero_id", "oly_anon_id", "oly_enc_id", "ref_src", "ref_url",
)

/** Names that mean something else on other sites. */
private val TrackersBySite = mapOf(
    "youtube.com" to setOf("si", "pp"), "youtu.be" to setOf("si"), "spotify.com" to setOf("si"),
    "x.com" to setOf("s", "t"), "twitter.com" to setOf("s", "t"), "tiktok.com" to setOf("_r", "_t"), "reddit.com" to setOf("share_id"),
)

/** Takes out of the links in [text] what is only there to follow people around. Everything else stays as it is. */
fun withoutTracking(text: String): String = LinkWithQuery.replace(text) { link ->
    val end = link.value.takeLastWhile { it in CLOSING_MARKS }
    val (address, query) = link.value.dropLast(end.length).split('?', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    val host = address.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
    val ofSite = TrackersBySite.entries.firstOrNull { (site, _) -> host == site || host.endsWith(".$site") }?.value.orEmpty()
    val parts = query.split('&')
    val kept = parts.filterNot {
        val name = it.substringBefore('=').lowercase()
        name.startsWith("utm_") || name in Trackers || name in ofSite
    }
    when {
        kept.size == parts.size -> link.value
        kept.isEmpty() -> address + end
        else -> address + kept.joinToString("&", prefix = "?") + end
    }
}
