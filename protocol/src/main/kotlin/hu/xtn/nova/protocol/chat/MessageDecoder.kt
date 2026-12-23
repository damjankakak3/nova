package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.FileKind

/** Makes sense of a received message. Clients of every age are around, so nothing here may fail. */
fun decodeMessage(wire: WireContent): ChatAction {
    val info = MessageInfo.decode(wire.info)
    val ranges = info.memberMentions.orEmpty() + info.everyoneMentions.orEmpty()
    val (text, mentions) = Shortcodes.replace(wire.text, ranges.mapNotNull { it.toMention(wire.text) })
    if (info.edit != null) return ChatAction.Edit(info.edit.token, text, mentions)
    if (info.reaction != null && info.quote != null) {
        val reaction = info.reaction
        return ChatAction.React(info.quote.token, ReactionCode.emoji(reaction.code ?: reaction.oldestCode, reaction.emoji))
    }
    if (info.poll?.type == PollInfo.OPTION) return ChatAction.PollOptionPosted(info.poll.quizText ?: wire.text)

    val message = ChatAction.NewMessage(
        content = ContentReader(wire.copy(text = text), info, mentions).read(),
        quote = info.quote?.toQuote(),
        isForwarded = info.forward?.label?.let { it.isEnabled && it.wasReceived } == true,
    )
    return info.resent?.let { ChatAction.Resent(it.token, it.sentAtMs, message) } ?: message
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
            MediaType.LINK -> link()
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
        val url = info.url ?: return MessageContent.Text(wire.text, mentions)
        if (wire.clientMediaType == ClientMediaType.GIF || info.contentType == "image/gif") {
            return MessageContent.Gif(url, width = info.thumbnailWidth ?: 0, height = info.thumbnailHeight ?: 0)
        }
        val text = info.text?.ifBlank { null } ?: wire.text.ifBlank { url }
        return MessageContent.Text(text, mentions, LinkPreview(url, info.title.orEmpty(), imageUrl = info.thumbnailUrl.orEmpty()))
    }

    private fun contact(): MessageContent {
        val phone = info.phone?.ifBlank { null } ?: info.viberPhone.orEmpty()
        val name = info.name.orEmpty()
        return if (phone.isEmpty() && name.isEmpty()) MessageContent.Unsupported(wire.mediaType, wire.text)
        else MessageContent.SharedContact(name, phone)
    }

    private fun poll(poll: PollInfo): MessageContent {
        val options = poll.options.orEmpty().mapIndexed { index, option ->
            val token = option.token.takeIf { it != 0L } ?: poll.tokens?.getOrNull(index) ?: 0
            PollOption(option.quizText ?: option.name, token)
        }
        return MessageContent.Poll(poll.quizText ?: wire.text, options, poll.allowsMultiple == true)
    }

    /** Bots build cards out of cells. What remains of one here is its text and its first link. */
    private fun botMessage(bot: BotMessage): MessageContent {
        val cells = bot.card?.items.orEmpty()
        val text = (listOfNotNull(bot.text) + cells.mapNotNull { it.text?.replace(TAG, "") })
            .filter { it.isNotBlank() }.joinToString("\n").ifEmpty { wire.text }
        val image = cells.firstNotNullOfOrNull { it.imageUrl ?: it.image ?: it.background } ?: bot.media ?: bot.thumbnail
        val url = cells.firstNotNullOfOrNull { it.action?.parameters?.url ?: it.link?.takeIf { link -> link.startsWith("http") } }
            ?: image
        if (text.isBlank() && url == null) return MessageContent.Unsupported(wire.mediaType)
        return MessageContent.Text(text, link = url?.let { LinkPreview(it, imageUrl = image.orEmpty()) })
    }

    private companion object {
        val TAG = Regex("<[^>]*>")
        val FILES = setOf(MediaType.PHOTO, MediaType.OLD_VOICE, MediaType.VIDEO, MediaType.FILE, MediaType.OLD_VIDEO_NOTE)
    }
}
