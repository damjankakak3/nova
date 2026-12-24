package hu.xtn.nova.ui.conversation

import hu.xtn.nova.data.GroupRole
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.protocol.chat.Mention
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MentionsTest {
    private val members = listOf(member("1", "Anna"), member("2", "Anna Kis"), member("3", null))

    @Test
    fun `finds the longest name after an at sign`() {
        assertEquals(listOf(Mention(3, 12, "2"), Mention(17, 22, "1")), findMentions("Hi @Anna Kis and @Anna", members))
    }

    @Test
    fun `leaves other at signs alone`() {
        assertEquals(emptyList<Mention>(), findMentions("me@example.com @nobody @", members))
    }

    @Test
    fun `suggests while a name is being typed`() {
        assertEquals("An", mentionQuery("Hi @An", 6))
        assertEquals("", mentionQuery("@", 1))
        assertNull(mentionQuery("me@example", 10))
        assertNull(mentionQuery("no name here", 12))
    }

    private fun member(id: String, name: String?) = MemberWithContact(id, GroupRole.MEMBER, name, null)
}
