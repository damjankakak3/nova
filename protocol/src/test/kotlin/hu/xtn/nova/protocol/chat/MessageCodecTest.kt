package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.FileKind
import hu.xtn.nova.protocol.media.MediaKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MessageCodecTest {
    private val encoder = MessageEncoder(ownMemberId = "me")
    private val key = MediaKey(ByteArray(16) { 1 }, ByteArray(16) { 2 })

    private fun file(name: String, kind: FileKind) =
        RemoteFile(objectId = 7, key = key, name = name, size = 1234, kind = kind, hash = "hash")

    private fun roundTrip(content: MessageContent, groupId: Long? = null) =
        (decodeMessage(encoder.message(content, groupId)) as ChatAction.NewMessage).content

    @Test
    fun `every kind of content survives being sent`() {
        val contents = listOf(
            MessageContent.Text("hello @Anna and @all", listOf(Mention(6, 11, "anna"), Mention(16, 20))),
            MessageContent.Photo(file("a.jpg", FileKind.PHOTO), "caption", 800, 600),
            MessageContent.Video(file("a.mp4", FileKind.VIDEO), "caption", 12_345, 800, 600),
            MessageContent.VideoNote(file("a.vptt", FileKind.VIDEO), 4_200),
            MessageContent.Voice(file("a.m4a", FileKind.DOCUMENT), 4_200, listOf(0, 50, 100)),
            MessageContent.Document(file("a.pdf", FileKind.DOCUMENT)),
            MessageContent.Gif(file = file("a.gif", FileKind.DOCUMENT), width = 100, height = 50),
            MessageContent.Gif(url = "https://example.com/a.gif", width = 100, height = 50),
            MessageContent.Sticker(id = 40133, packId = 40100),
            MessageContent.Sticker(id = 3, customPackId = "pack", url = "https://example.com/3.png"),
            MessageContent.Location(47.4979123, -19.0402345, "Budapest"),
            MessageContent.SharedContact("Anna", "+3610000000"),
        )
        for (content in contents) {
            assertEquals(content, roundTrip(content))
            assertEquals(content, roundTrip(content, groupId = 5))
        }
    }

    @Test
    fun `a poll carries the tokens of its options`() {
        val poll = MessageContent.Poll("Lunch?", listOf(PollOption("Yes", -5), PollOption("No", 9)), allowsMultiple = true)
        assertEquals(poll, roundTrip(poll, groupId = 5))
        assertEquals(ChatAction.PollOptionPosted("Yes"), decodeMessage(encoder.pollOption("Yes", groupId = 5)))
    }

    @Test
    fun `replies, forwards and resent messages keep their origin`() {
        val quote = Quote(77, "anna", content = MessageContent.Text("question"))
        val wire = encoder.message(
            MessageContent.Text("answer"), groupId = 5, quote, isForwarded = true,
            original = MessageEncoder.Original(token = 88, sentAtMs = 1000),
        )
        assertEquals("anna", wire.repliedMemberId)
        val expected = ChatAction.NewMessage(MessageContent.Text("answer"), quote, isForwarded = true)
        assertEquals(ChatAction.Resent(88, 1000, expected), decodeMessage(wire))
    }

    @Test
    fun `edits and reactions name the message they change`() {
        assertEquals(ChatAction.Edit(77, "new", emptyList()), decodeMessage(encoder.edit(77, "new", emptyList())))
        val target = Quote(77, senderId = "", content = MessageContent.Text("hi"))
        for (emoji in listOf("💜", "👍", "🦊", null)) {
            assertEquals(ChatAction.React(77, emoji), decodeMessage(encoder.reaction(target, emoji, previous = "😮")))
        }
    }

    @Test
    fun `damaged metadata does not hide the message`() {
        val wire = WireContent(text = "hi", info = """{"quote":{"token":"5","memberID":"anna"},"edit":3,"textMetaInfo":[{"start":0}]}""")
        val action = decodeMessage(wire) as ChatAction.NewMessage
        assertEquals(MessageContent.Text("hi"), action.content)
        assertEquals(5, action.quote?.token)
        assertTrue(decodeMessage(WireContent(text = "hi", info = "not json")) is ChatAction.NewMessage)
    }

    @Test
    fun `tokens above the signed range are read`() {
        val wire = WireContent(info = """{"edit":{"token":18446744073709551615}}""", text = "x")
        assertEquals(ChatAction.Edit(-1, "x", emptyList()), decodeMessage(wire))
    }

    @Test
    fun `old voice messages tell their length in seconds`() {
        val voice = decodeMessage(WireContent(mediaType = 2, downloadId = "a", duration = 7)) as ChatAction.NewMessage
        assertEquals(7000, (voice.content as MessageContent.Voice).durationMs)
        assertEquals(FileKind.SPEEX_VOICE, (voice.content as MessageContent.Voice).file.kind)
    }

    @Test
    fun `words in brackets become emoji and mentions stay in place`() {
        val (text, mentions) = Shortcodes.replace("(smiley) @Anna (heart) (not one)", listOf(Mention(9, 14, "a")))
        assertEquals("\uD83D\uDE03 @Anna", text.substring(0, 8))
        assertTrue(text.endsWith("(not one)"))
        assertEquals("@Anna", mentions.single().run { text.substring(start, end) })
    }

    private fun content(wire: WireContent) = (decodeMessage(wire) as ChatAction.NewMessage).content

    @Test
    fun `a poll may only refer to its options`() {
        val info = """{"poll":{"type":"poll","tokens":[6316639272534721643,"6316639272534721644"],"multiple":false,"groupID":"5","senderID":"a","mode":0}}"""
        assertEquals(
            MessageContent.Poll("Which?", listOf(PollOption("", 6316639272534721643), PollOption("", 6316639272534721644))),
            content(WireContent(clientMediaType = 105, text = "Which?", info = info)),
        )
    }

    @Test
    fun `a link with a preview comes as a card`() {
        val card = """[{"Columns":6,"Rows":4,"BgMedia":"https://a.example/big.jpg","ActionBody":"https://example.com/page"},
            {"Columns":6,"Rows":1,"Text":"<b>Title &amp; more</b>","Action":{"parameters":{"url":"https://example.com/page"}}},
            {"Columns":6,"Rows":1,"Text":"<font color='#777'>example.com</font>"}, 5]"""
        val expected = LinkPreview("https://example.com/page", "Title & more", "example.com", "https://a.example/big.jpg")
        for (type in listOf(7, 8, 12)) {
            assertEquals(MessageContent.Text("https://example.com/page", link = expected), content(WireContent(type, text = card)))
        }
    }

    @Test
    fun `a GIF from the panel of the official app is not a link`() {
        val info = """{"Type":"image","URL":"https://media.example/a/giphy.gif?x=1","ClientInnerMessageType":"expressionPanelGif","ThumbnailWidth":200,"ThumbnailHeight":100}"""
        assertEquals(MessageContent.Gif("https://media.example/a/giphy.gif?x=1", width = 200, height = 100), content(WireContent(8, info = info)))
    }

    @Test
    fun `the purple heart is a reaction of Viber`() {
        assertEquals(1, ReactionCode.of("\uD83D\uDC9C"))
        assertEquals("\uD83D\uDC9C", ReactionCode.emoji(1, null))
        assertEquals(ReactionCode.EMOJI, ReactionCode.of("\u2764\uFE0F"))
    }
}
