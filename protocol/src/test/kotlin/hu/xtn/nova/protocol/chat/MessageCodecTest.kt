package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.FileKind
import hu.xtn.nova.protocol.media.MediaKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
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
    fun `a reaction can be sent again as well`() {
        val wire = encoder.reaction(Quote(77, "anna", content = MessageContent.Text("question")), "\uD83D\uDE2E", previous = null)
        val again = wire.copy(info = MessageInfo.decode(wire.info).copy(resent = ResentMessage(88, 1000)).encode())
        assertEquals(ChatAction.Resent(88, 1000, decodeMessage(wire)), decodeMessage(again))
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
    fun `a link with a preview may also look like the message of a bot`() {
        val info = """{"pa_message_data":{"type":"rich_media","tracking_data":"{}","pa_info":{"name":"","id":"1","uri":""},"rich_media":{"Buttons":[
            {"Columns":6,"Rows":4,"BgColor":"#fff","ActionType":"open-url","ActionBody":"https://example.com/a","Image":"https://a.example/i.jpg","Silent":true,"OpenURLType":"internal"},
            {"Columns":6,"Rows":2,"Text":"<font size=12><b>Title</b></font>","ActionBody":"https://example.com/a"},
            {"Columns":6,"Rows":1,"Text":"<font size=12>example.com</font>","ActionBody":"https://example.com/a"}],
            "Type":"rich_media","ButtonsGroupColumns":6,"ButtonsGroupRows":7},"alt_text":"https://example.com/a","min_api_version":2}}"""
        assertEquals(
            MessageContent.Text("https://example.com/a", link = LinkPreview("https://example.com/a", "Title", "example.com", "https://a.example/i.jpg")),
            content(WireContent(12, info = info)),
        )
    }

    /** How files are described differs between the official apps for Android and iOS and between their versions. */
    @Test
    fun `files from every official app are recognized`() {
        fun read(mediaType: Int, info: String) = content(WireContent(mediaType, info = "{$info,\"_ios_send_origin\":0}", downloadId = "abc", bucket = "b"))
        val android = read(1, """"aiReplyInfo":{"isGenerationEnabled":false},"fileInfo":{"ContentType":"PIC","Duration":0,"FileExt":"jpg","FileHash":"h","FileName":"a.jpg","FileSize":5,"mediaInfo":{"Height":4,"isSendImageInHd":false,"MediaType":"image","Width":3},"OrigSize":5}""")
        assertEquals(listOf(3, 4), (android as MessageContent.Photo).run { listOf(width, height) })
        val iosPhoto = read(1, """"fileInfo":{"FileName":"a","Type":"unknown","mediaInfo":{"ios_origin":"photo","Height":4,"MediaType":"image","Width":3}}""")
        assertEquals(3, (iosPhoto as MessageContent.Photo).width)
        val androidVoice = read(10, """"audio_ptt":{"duration":2591,"bars_info":"1,2,99"},"fileInfo":{"ContentType":"FILE","Duration":0,"FileExt":"m4a","FileHash":"h","FileName":"v.m4a","FileSize":5,"OrigSize":5},"pttVersion":3""")
        assertEquals(2591 to listOf(1, 2, 99), (androidVoice as MessageContent.Voice).run { durationMs.toInt() to waveform })
        val iosVoice = read(10, """"fileInfo":{"ContentType":"m4a","Type":"unknown","FileSize":5,"FileExt":"m4a","FileName":"v","OrigSize":5},"audio_ptt":{"bars_info":"","duration":2235,"pitch":0},"pttVersion":3""")
        assertEquals(2235, (iosVoice as MessageContent.Voice).durationMs)
        val document = read(10, """"fileInfo":{"ContentType":"FILE","Duration":0,"FileExt":"json","FileHash":"h","FileName":"a.json","FileSize":5,"OrigSize":5}""")
        assertEquals("a.json", (document as MessageContent.Document).file.name)
        val androidNote = read(3, """"fileInfo":{"ContentType":"FILE","Duration":9497,"FileExt":"vptt","FileName":"n.vptt","FileSize":5,"mediaInfo":{"Height":800,"MediaType":"video","Width":600}},"ivmInfo":{"shape":"circle"}""")
        assertEquals(9497, (androidNote as MessageContent.VideoNote).durationMs)
        assertInstanceOf(MessageContent.VideoNote::class.java, read(3, """"fileInfo":{"Type":"unknown","FileSize":5,"FileExt":"vptt","FileName":"n"},"ThumbnailInfo":{"ThumbnailEP":""},"ivmInfo":{"shape":"circle"}"""))
        val iosVideo = read(3, """"fileInfo":{"Type":"unknown","FileSize":5,"mediaInfo":{"ios_origin":"video","Height":1920,"MediaType":"video","Width":1080},"FileName":"v"}""")
        assertEquals(1080, (iosVideo as MessageContent.Video).width)
        assertEquals(MessageContent.Sticker(24306, 24300), content(WireContent(4, objectId = 24306)))
    }

    @Test
    fun `a video note has the extension that makes it round, whatever its file is called`() {
        for (name in listOf("1a2b.mp4", "n", "")) {
            val wire = encoder.message(MessageContent.VideoNote(RemoteFile(name = name, kind = FileKind.VIDEO), 4_200), groupId = null)
            assertEquals("vptt", MessageInfo.decode(wire.info).file?.extension)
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
