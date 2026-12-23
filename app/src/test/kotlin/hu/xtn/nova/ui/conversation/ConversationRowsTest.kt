package hu.xtn.nova.ui.conversation

import hu.xtn.nova.data.GroupRole
import hu.xtn.nova.data.MemberWithContact
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageItem
import hu.xtn.nova.protocol.chat.Mention
import hu.xtn.nova.protocol.chat.MessageContent
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationRowsTest {
    private val day = 24 * 60 * 60_000L

    private fun item(token: Long, sentAt: Long, senderId: String? = "a") = MessageItem(
        Message(id = token, chatId = 1, token = token, senderId = senderId, sentAt = sentAt, content = MessageContent.Text("$token")),
        senderName = null,
        senderPhotoId = null,
    )

    private fun rows(vararg items: MessageItem, unreadAfter: Long = 0) =
        buildRows(items.toList(), emptyMap(), unreadAfter) { LocalDate.ofEpochDay(it / day) }

    @Test
    fun `separates days above their first message`() {
        val rows = rows(item(3, day + 2), item(2, day + 1), item(1, 0))
        assertEquals(listOf<Any>(3L, 2L, "1", 1L, "0"), rows.map { it.key })
    }

    @Test
    fun `marks where the unread messages begin`() {
        val rows = rows(item(4, 4), item(3, 3), item(2, 2, senderId = null), item(1, 1), unreadAfter = 1)
        assertEquals(listOf<Any>(4L, 3L, "unread", 2L, 1L, "0"), rows.map { it.key })
    }

    @Test
    fun `joins messages one person sends in a row`() {
        val (third, second, first) = rows(item(3, 3, senderId = "b"), item(2, 2), item(1, 1)).filterIsInstance<ConversationRow.Bubble>()
        assertTrue(first.startsRun && !first.endsRun)
        assertTrue(!second.startsRun && second.endsRun)
        assertTrue(third.startsRun && third.endsRun)
    }

    @Test
    fun `finds mentions, longest name first`() {
        val members = listOf("Anna" to "1", "Anna Maria" to "2").map { MemberWithContact(it.second, GroupRole.MEMBER, it.first, null) }
        assertEquals(listOf(Mention(3, 14, "2"), Mention(15, 20, "1")), findMentions("hi @Anna Maria @Anna x@y", members))
    }

    @Test
    fun `knows when a mention is being typed`() {
        assertEquals("An", mentionQuery("hi @An", 6))
        assertNull(mentionQuery("a@b", 3))
        assertNull(mentionQuery("hello", 5))
    }

    @Test
    fun `shows only a few emoji large`() {
        assertTrue(isShortEmoji("👍"))
        assertTrue(isShortEmoji("❤️😂"))
        assertFalse(isShortEmoji("ok 👍"))
        assertFalse(isShortEmoji("..."))
        assertFalse(isShortEmoji("👍👍👍👍"))
    }
}
