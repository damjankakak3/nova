package hu.xtn.nova.protocol.chat

import kotlin.math.roundToInt

/** Writes what this account says in the form that the official clients understand. */
class MessageEncoder(private val ownMemberId: String) {

    /** [groupId] is null in a direct chat. The options of a poll need their tokens already, see [pollOption]. */
    fun message(
        content: MessageContent,
        groupId: Long?,
        quote: Quote? = null,
        isForwarded: Boolean = false,
        thumbnail: ByteArray? = null,
        /** Set when the message is sent again to someone who could not read it. */
        original: Original? = null,
    ): WireContent {
        val wire = encode(content, groupId)
        val info = wire.info.copy(
            quote = quote?.let(::quoted),
            forward = if (isForwarded) Forward(ForwardLabel(isEnabled = true, wasReceived = true), count = 1) else null,
            resent = original?.let { ResentMessage(it.token, it.sentAtMs) },
        )
        return wire.content.copy(
            info = info.encode(),
            thumbnail = thumbnail ?: ByteArray(0),
            mediaExtra = wire.extra.copy(originalToken = quote?.token).encode(),
            messageExtra = MessageExtra(isReply = if (quote == null) 0 else 1, parentToken = quote?.token).encode(),
            repliedMemberId = quote?.let(::senderOf).orEmpty(),
        )
    }

    class Original(val token: Long, val sentAtMs: Long)

    /** A hidden message that carries one option of a poll. Its token identifies the option in the poll itself. */
    fun pollOption(text: String, groupId: Long): WireContent = WireContent(
        text = text,
        info = MessageInfo(poll = PollInfo(PollInfo.OPTION, groupId = groupId.toString(), senderId = ownMemberId)).encode(),
        extraFlags = FLAG_POLL,
    )

    fun edit(token: Long, text: String, mentions: List<Mention>): WireContent = WireContent(
        text = text,
        info = MessageInfo(edit = EditedMessage(token)).withMentions(mentions).encode(),
        messageExtra = MessageExtra(isReply = 0).encode(),
    )

    /** Reacts to [target] in a direct chat. For groups there is [groupReaction]. */
    fun reaction(target: Quote, emoji: String?, previous: String?): WireContent {
        val code = ReactionCode.of(emoji)
        val reaction = DirectReaction(
            oldestCode = if (code <= ReactionCode.LAST_OLD) code else ReactionCode.HEART,
            code = code,
            emoji = emoji.takeIf { code == ReactionCode.EMOJI },
        )
        return WireContent(
            clientMediaType = ClientMediaType.EMOTICON,
            text = emoji?.let(ReactionCode::fallbackText).orEmpty(),
            info = MessageInfo(
                quote = quoted(target),
                reaction = reaction,
                backwardCompatibility = BackwardCompatibility(features = listOf(1), flags = 3),
                previousReaction = PreviousReaction(ReactionCode.of(previous), previous),
            ).encode(),
            mediaExtra = MediaExtra(originalToken = target.token).encode(),
            messageExtra = MessageExtra(isReply = 1, parentToken = target.token).encode(),
        )
    }

    /** [content] still lacks the JSON, which is made of [info] and [extra] once both are complete. */
    private class Draft(val content: WireContent, val info: MessageInfo = MessageInfo(), val extra: MediaExtra = MediaExtra())

    private fun encode(content: MessageContent, groupId: Long?): Draft = when (content) {
        is MessageContent.Text -> Draft(
            WireContent(
                text = content.text,
                mentionedMemberIds = content.mentions.map { it.memberId }.filter { it.isNotEmpty() }.distinct(),
                extraFlags = if (content.mentions.any { it.memberId.isEmpty() }) FLAG_MENTIONS_EVERYONE else 0,
            ),
            MessageInfo().withMentions(content.mentions),
        )

        is MessageContent.Photo -> file(
            content.file, MediaType.PHOTO, clientType = 1, "PIC",
            text = content.caption,
            picture = PictureInfo("image", content.width, content.height, isHd = false),
            defaultName = "image.jpg",
        )

        is MessageContent.Video -> file(
            content.file, MediaType.VIDEO, clientType = 3, "VIDEO",
            text = content.caption,
            picture = PictureInfo("video", content.width, content.height),
            defaultName = "video.mp4",
            durationMs = content.durationMs,
        )

        // The official app shows any other extension as an ordinary video.
        is MessageContent.VideoNote -> file(
            content.file.copy(name = content.file.name.substringBeforeLast('.').ifEmpty { "video_note" } + ".vptt"),
            MediaType.VIDEO, ClientMediaType.VIDEO_NOTE, "VIDEO",
            picture = PictureInfo("video", VIDEO_NOTE_SIZE, VIDEO_NOTE_SIZE),
            durationMs = content.durationMs,
        ) { it.copy(videoNote = VideoNoteInfo()) }

        is MessageContent.Voice -> voice(content, isGroup = groupId != null)
        is MessageContent.Document ->
            file(content.file, MediaType.FILE, clientType = 10, "FILE", defaultName = "file")

        is MessageContent.Gif -> gif(content)
        is MessageContent.Sticker -> sticker(content)
        is MessageContent.Location -> Draft(
            WireContent(
                MediaType.LOCATION, clientMediaType = 5,
                text = content.address,
                latitude = (content.latitude * DEGREE).roundToInt(),
                longitude = (content.longitude * DEGREE).roundToInt(),
            ),
            MessageInfo(address = content.address.ifEmpty { null }),
        )

        is MessageContent.SharedContact -> Draft(
            WireContent(MediaType.CONTACT, clientMediaType = 9, text = "${content.name} ${content.phone}".trim()),
            MessageInfo(
                name = content.name.ifEmpty { content.phone },
                sortName = content.name.ifEmpty { content.phone },
                phone = content.phone,
                viberPhone = content.phone.takeIf { it.startsWith("+") }.orEmpty(),
                avatarId = "",
            ),
        )

        is MessageContent.Poll -> Draft(
            WireContent(clientMediaType = ClientMediaType.POLL, text = content.question, extraFlags = FLAG_POLL),
            MessageInfo(
                poll = PollInfo(
                    PollInfo.QUESTION,
                    tokens = content.options.map { it.token },
                    allowsMultiple = content.allowsMultiple,
                    groupId = groupId?.toString().orEmpty(),
                    senderId = ownMemberId,
                    options = content.options.map { PollInfoOption(it.text, it.token) },
                ),
            ),
            MediaExtra(isQuestion = 1),
        )

        is MessageContent.Event, is MessageContent.Call, is MessageContent.Unsupported, MessageContent.Unreadable ->
            throw IllegalArgumentException("${content::class.simpleName} cannot be sent")
    }

    private fun voice(content: MessageContent.Voice, isGroup: Boolean): Draft {
        val seconds = (content.durationMs + 500) / 1000
        return file(
            content.file, MediaType.FILE, ClientMediaType.VOICE, "AUDIO",
            defaultName = "voice.m4a",
            durationMs = if (isGroup) seconds else content.durationMs,
        ) {
            it.copy(
                file = it.file?.copy(duration = seconds.toDouble()),
                pttVersion = 3,
                voice = VoiceInfo(content.durationMs, content.waveform.joinToString(",")),
            )
        }
    }

    private fun gif(content: MessageContent.Gif): Draft {
        val file = content.file ?: return Draft(
            WireContent(MediaType.LINK, ClientMediaType.GIF),
            MessageInfo(
                type = "image",
                url = content.url,
                contentType = "image/gif",
                thumbnailUrl = content.url,
                thumbnailType = "image/gif",
                thumbnailWidth = content.width,
                thumbnailHeight = content.height,
                source = "expressionPanelGif",
            ),
        )
        return file(
            file, MediaType.FILE, ClientMediaType.GIF, "FILE",
            picture = PictureInfo("GIF", content.width, content.height),
            defaultName = "image.gif",
        )
    }

    private fun sticker(content: MessageContent.Sticker): Draft {
        if (content.customPackId.isEmpty()) {
            return Draft(WireContent(MediaType.STICKER, clientMediaType = 4, objectId = content.id))
        }
        return Draft(
            WireContent(MediaType.LINK, ClientMediaType.CUSTOM_STICKER),
            MessageInfo(
                customSticker = CustomSticker(content.customPackId, content.id, flags = 1),
                type = "image",
                url = content.url,
                title = "%02d.png".format(content.id),
                text = content.url,
                contentType = "image/png",
                contentLength = 10,
                thumbnailUrl = content.url,
                thumbnailType = "image/png",
                thumbnailWidth = 490,
                thumbnailHeight = 490,
            ),
        )
    }

    private fun file(
        file: RemoteFile,
        mediaType: Int,
        clientType: Long,
        type: String,
        text: String = "",
        picture: PictureInfo? = null,
        defaultName: String = "",
        durationMs: Long = 0,
        complete: (MessageInfo) -> MessageInfo = { it },
    ): Draft {
        val name = file.name.ifEmpty { defaultName }
        return Draft(
            WireContent(
                mediaType, clientType, text,
                objectId = file.objectId,
                downloadId = file.downloadId,
                bucket = file.bucket,
                mediaKey = file.key,
                duration = durationMs,
            ),
            complete(
                MessageInfo(
                    file = FileInfo(
                        name = name,
                        extension = name.substringAfterLast('.', "/"),
                        size = file.size,
                        originalSize = file.size,
                        hash = file.hash,
                        type = type,
                        duration = durationMs.takeIf { it > 0 }?.toDouble(),
                        picture = picture,
                    ),
                    encryption = file.key?.let(::FileEncryption),
                    thumbnail = file.thumbnailKey?.let(::ThumbnailEncryption),
                ),
            ),
        )
    }

    private fun senderOf(quote: Quote) = quote.senderId.ifEmpty { ownMemberId }

    private fun quoted(quote: Quote): QuotedMessage {
        val content = encode(if (quote.content.isSendable) quote.content else MessageContent.Text(""), null).content
        return QuotedMessage(quote.token, content.mediaType, senderOf(quote), content.text.take(MAX_QUOTE_LENGTH))
    }

    private fun MessageInfo.withMentions(mentions: List<Mention>): MessageInfo {
        val (everyone, members) = mentions.partition { it.memberId.isEmpty() }
        return copy(
            memberMentions = members.map { TextRange(it.end, it.memberId, it.start, TextRange.MEMBER) }.ifEmpty { null },
            everyoneMentions = everyone.map { TextRange(it.end, null, it.start, TextRange.EVERYONE) }.ifEmpty { null },
        )
    }

    private companion object {
        const val FLAG_POLL = 1L shl 6
        const val FLAG_MENTIONS_EVERYONE = 1L shl 18
        const val VIDEO_NOTE_SIZE = 480
        const val MAX_QUOTE_LENGTH = 120
    }
}

private val MessageContent.isSendable: Boolean
    get() = this !is MessageContent.Event && this !is MessageContent.Call && this !is MessageContent.Unsupported && this != MessageContent.Unreadable
