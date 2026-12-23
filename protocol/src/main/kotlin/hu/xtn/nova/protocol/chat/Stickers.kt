package hu.xtn.nova.protocol.chat

/** Where the picture of one of Viber's own stickers is. */
fun stickerUrl(sticker: MessageContent.Sticker): String =
    sticker.url.ifEmpty { "$STICKERS/130/${packIdOf(sticker.id)}/${"%08d".format(sticker.id)}.png" }

/** The stickers of a pack are numbered from the id of the pack. */
internal fun packIdOf(stickerId: Long): Long = stickerId / 100 * 100

private const val STICKERS = "https://content.cdn.viber.com/stickers"
