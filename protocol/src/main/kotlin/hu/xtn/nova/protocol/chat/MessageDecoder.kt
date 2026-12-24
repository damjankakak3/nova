package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.FileKind

/** Makes sense of a received message. Clients of every age are around, so nothing here may fail. */
fun decodeMessage(wire: WireContent): ChatAction {
    val info = MessageInfo.decode(wire.info)
    val action = action(wire, info)
    return info.resent?.let { ChatAction.Resent(it.token, it.sentAtMs, action) } ?: action
}

private fun action(wire: WireContent, info: MessageInfo): ChatAction {
    val ranges = info.memberMentions.orEmpty() + info.everyoneMentions.orEmpty()
    val (text, mentions) = Shortcodes.replace(wire.text, ranges.mapNotNull { it.toMention(wire.text) })
    if (info.edit != null) return ChatAction.Edit(info.edit.token, text, mentions)
    if (info.reaction != null && info.quote != null) {
        val reaction = info.reaction
        return ChatAction.React(info.quote.token, ReactionCode.emoji(reaction.code ?: reaction.oldestCode, reaction.emoji))
    }
    if (info.poll?.type == PollInfo.OPTION) return ChatAction.PollOptionPosted(info.poll.quizText ?: wire.text)

    return ChatAction.NewMessage(
        content = ContentReader(wire.copy(text = text), info, mentions).read(),
        quote = info.quote?.toQuote(),
        isForwarded = info.forward?.label?.let { it.isEnabled && it.wasReceived } == true,
    )
}

private fun TextRange.toMention(text: String): Mention? {
    if (start < 0 || end > text.length || start >= end) return null
    return when (type) {
        TextRange.MEMBER -> memberId?.let { Mention(start, end, it) }
        TextRange.EVERYONE -> Mention(start, end)
        else -> null
    }
}

private fun QuotedMessage.toQuote(): Quote {
    val content = when (mediaType) {
        MediaType.TEXT -> MessageContent.Text(Shortcodes.replace(text))
        // The text of anything else is only a description, or JSON.
        MediaType.PHOTO -> MessageContent.Photo(RemoteFile())
        MediaType.OLD_VOICE -> MessageContent.Voice(RemoteFile())
        MediaType.VIDEO -> MessageContent.Video(RemoteFile())
        MediaType.OLD_VIDEO_NOTE -> MessageContent.VideoNote(RemoteFile())
        MediaType.STICKER, MediaType.ANIMATED_STICKER -> MessageContent.Sticker(id = 0)
        MediaType.LOCATION -> MessageContent.Location(0.0, 0.0)
        MediaType.CONTACT -> MessageContent.SharedContact(name = "", phone = "")
        MediaType.FILE -> MessageContent.Document(RemoteFile())
        else -> MessageContent.Unsupported(mediaType, text)
    }
    return Quote(token, senderId, content = content)
}

private class ContentReader(private val wire: WireContent, private val info: MessageInfo, private val mentions: List<Mention>) {
    private val fileType = info.file?.type.orEmpty().uppercase()
    private val pictureType = info.file?.picture?.type.orEmpty().lowercase()

    fun read(): MessageContent = when {
        info.poll?.type == PollInfo.QUESTION -> poll(info.poll)
        info.customSticker != null -> customSticker(info.customSticker)
        info.bot != null -> botMessage(info.bot)
        info.file != null || wire.mediaType in FILES -> file()
        else -> when (wire.mediaType) {
            MediaType.TEXT -> MessageContent.Text(wire.text, mentions)
            MediaType.STICKER, MediaType.ANIMATED_STICKER -> sticker()
            MediaType.LOCATION ->
                MessageContent.Location(wire.latitude / DEGREE, wire.longitude / DEGREE, info.address ?: info.title ?: "")
            MediaType.LINK, MediaType.CARD, MediaType.BOT_CARD -> link()
            MediaType.CONTACT -> contact()
            else -> MessageContent.Unsupported(wire.mediaType, wire.text)
        }
    }

    private fun file(): MessageContent {
        val picture = info.file?.picture
        return when {
            info.videoNote != null || wire.clientMediaType == ClientMediaType.VIDEO_NOTE ||
                wire.mediaType == MediaType.OLD_VIDEO_NOTE || info.file?.extension == "vptt" ->
                MessageContent.VideoNote(remoteFile(), videoDuration())

            info.voice != null || wire.mediaType == MediaType.OLD_VOICE || fileType == "AUDIO" ->
                MessageContent.Voice(remoteFile(), voiceDuration(), waveform())

            pictureType == "gif" || wire.clientMediaType == ClientMediaType.GIF ->
                MessageContent.Gif(file = remoteFile(), width = picture?.width ?: 0, height = picture?.height ?: 0)

            wire.mediaType == MediaType.PHOTO ->
                MessageContent.Photo(remoteFile(), wire.text, picture?.width ?: 0, picture?.height ?: 0)

            wire.mediaType == MediaType.VIDEO ->
                MessageContent.Video(remoteFile(), wire.text, videoDuration(), picture?.width ?: 0, picture?.height ?: 0)

            wire.mediaType == MediaType.FILE -> MessageContent.Document(remoteFile())
            else -> MessageContent.Unsupported(wire.mediaType, wire.text)
        }
    }

    private fun remoteFile() = RemoteFile(
        objectId = wire.objectId,
        downloadId = wire.downloadId,
        bucket = wire.bucket,
        key = (wire.mediaKey ?: info.encryption?.key)?.takeIf { it.isEncrypted },
        name = info.file?.name.orEmpty(),
        size = info.file?.size ?: 0,
        kind = when (wire.mediaType) {
            MediaType.PHOTO -> FileKind.PHOTO
            MediaType.VIDEO -> FileKind.VIDEO
            MediaType.OLD_VOICE -> FileKind.SPEEX_VOICE
            else -> FileKind.DOCUMENT
        },
        hash = info.file?.hash.orEmpty(),
        thumbnailKey = info.thumbnail?.key?.takeIf { it.isEncrypted },
    )

    private fun videoDuration(): Long = wire.duration.takeIf { it > 0 } ?: info.file?.duration?.toLong() ?: 0

    /** Without the exact duration there is only one that is in seconds or milliseconds, depending on the sender. */
    private fun voiceDuration(): Long {
        val exact = info.voice?.durationMs ?: 0
        if (exact > 0) return exact
        val duration = wire.duration.takeIf { it > 0 } ?: info.file?.duration?.toLong() ?: 0
        return if (duration < 1000) duration * 1000 else duration
    }

    private fun waveform(): List<Int> =
        info.voice?.waveform.orEmpty().split(',').mapNotNull { it.trim().toDoubleOrNull()?.toInt()?.coerceIn(0, 100) }

    private fun sticker(): MessageContent {
        val id = wire.objectId.takeIf { it > 0 } ?: wire.downloadId.toLongOrNull(16)
        return if (id == null) MessageContent.Unsupported(wire.mediaType) else MessageContent.Sticker(id, packIdOf(id))
    }

    private fun customSticker(sticker: CustomSticker) =
        MessageContent.Sticker(sticker.number, customPackId = sticker.packId, url = info.url ?: info.thumbnailUrl ?: "")

    private fun link(): MessageContent {
        cardItems(wire.text)?.let { return card(it) }
        val url = webUrl(info.url) ?: return MessageContent.Text(wire.text, mentions)
        if (isGif(url)) return MessageContent.Gif(url, width = info.thumbnailWidth ?: 0, height = info.thumbnailHeight ?: 0)
        val text = info.text?.ifBlank { null } ?: wire.text.ifBlank { url }
        val picture = info.thumbnailUrl?.ifEmpty { null } ?: url.takeIf { info.contentType?.startsWith("image/") == true }
        return MessageContent.Text(text, mentions, LinkPreview(url, info.title.orEmpty(), imageUrl = picture.orEmpty()))
    }

    private fun isGif(url: String) = wire.clientMediaType == ClientMediaType.GIF || info.contentType == "image/gif" ||
        info.thumbnailType == "image/gif" || info.source.equals("expressionPanelGif", ignoreCase = true) ||
        info.type.equals("gif", ignoreCase = true) || url.substringBefore('?').endsWith(".gif", ignoreCase = true)

    /** The official apps send a link with its preview as a card of a picture, a title and a line of text. */
    private fun card(items: List<CardItem>): MessageContent {
        val url = items.firstNotNullOfOrNull { it.url }
        val lines = items.flatMap { it.lines }.distinct()
        if (url == null) return MessageContent.Text(lines.joinToString("\n"))
        val picture = items.filter { it.picture != null }.maxByOrNull { it.columns * it.rows }?.picture
        val labels = lines - url
        return MessageContent.Text(url, link = LinkPreview(url, labels.firstOrNull().orEmpty(), labels.getOrNull(1).orEmpty(), picture.orEmpty()))
    }

    private fun contact(): MessageContent {
        val phone = info.phone?.ifBlank { null } ?: info.viberPhone.orEmpty()
        val name = info.name.orEmpty()
        return if (phone.isEmpty() && name.isEmpty()) MessageContent.Unsupported(wire.mediaType, wire.text)
        else MessageContent.SharedContact(name, phone)
    }

    /** Some clients only refer to the options, whose texts were sent in messages of their own. */
    private fun poll(poll: PollInfo): MessageContent {
        val given = poll.options.orEmpty()
        val tokens = poll.tokens.orEmpty()
        val options = List(maxOf(given.size, tokens.size)) { index ->
            val option = given.getOrNull(index)
            PollOption(option?.quizText ?: option?.name.orEmpty(), option?.token?.takeIf { it != 0L } ?: tokens.getOrElse(index) { 0 })
        }
        return MessageContent.Poll(poll.quizText ?: wire.text, options, poll.allowsMultiple == true)
    }

    /** Bots build cards out of cells. What remains of one here is its text and its first link. */
    private fun botMessage(bot: BotMessage): MessageContent {
        val items = bot.card?.items.orEmpty()
        if (webUrl(bot.alternative) != null && items.any { it.url != null }) return card(items)
        val text = (listOfNotNull(bot.text) + items.flatMap { it.lines }).filter(String::isNotBlank).joinToString("\n").ifEmpty { wire.text }
        val picture = items.firstNotNullOfOrNull { it.picture } ?: webUrl(bot.media) ?: webUrl(bot.thumbnail)
        val url = items.firstNotNullOfOrNull { it.url } ?: picture
        if (text.isBlank() && url == null) return MessageContent.Unsupported(wire.mediaType)
        return MessageContent.Text(text, link = url?.let { LinkPreview(it, imageUrl = picture.orEmpty()) })
    }

    private companion object {
        val FILES = setOf(MediaType.PHOTO, MediaType.OLD_VOICE, MediaType.VIDEO, MediaType.FILE, MediaType.OLD_VIDEO_NOTE)
    }
}
