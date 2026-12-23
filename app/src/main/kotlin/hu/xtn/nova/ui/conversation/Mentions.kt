package hu.xtn.nova.ui.conversation

import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.protocol.chat.Mention

/** The beginning of a name after an @ right before the [cursor], or null if none is being typed. */
fun mentionQuery(text: CharSequence, cursor: Int): String? {
    val start = text.subSequence(0, cursor).lastIndexOf('@')
    if (start < 0 || (start > 0 && !text[start - 1].isWhitespace())) return null
    return text.substring(start + 1, cursor).takeIf { it.length <= 30 && '\n' !in it }
}

/** Finds the [members] whose names follow an @ in a [text]. The longest name wins. */
fun findMentions(text: String, members: Collection<MemberWithContact>): List<Mention> {
    val byLength = members.filter { !it.name.isNullOrBlank() }.sortedByDescending { it.name!!.length }
    val mentions = mutableListOf<Mention>()
    var at = text.indexOf('@')
    while (at >= 0) {
        val member = byLength.firstOrNull { text.startsWith(it.name!!, at + 1) }
        val end = at + 1 + (member?.name?.length ?: 0)
        if (member != null) mentions += Mention(at, end, member.memberId)
        at = text.indexOf('@', end)
    }
    return mentions
}
