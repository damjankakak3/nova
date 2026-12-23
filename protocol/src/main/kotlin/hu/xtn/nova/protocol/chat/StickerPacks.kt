package hu.xtn.nova.protocol.chat

/** A free pack of Viber. Its first sticker stands for the pack. */
class StickerPack(val id: Long, val name: String, val stickers: List<MessageContent.Sticker>)

val StickerPacks: List<StickerPack> = listOf(
    pack(
        400, "Classic",
        listOf(404, 437, 423, 420, 407, 400, 401, 402, 403, 405, 406) + (408..419) + 421,
    ),
    pack(114400, "Violet", (114400..114423).toList()),
    pack(40100, "Freddie", (40100..40119) + listOf(40133, 40138, 40140, 40151)),
    pack(46100, "LegCat", (46100..46119).toList()),
    pack(24300, "Reactions", (24300..24319).toList()),
    pack(7300, "Vibes", (7300..7319).toList()),
    pack(135100, "Express", (135100..135119).toList()),
)

private fun pack(id: Long, name: String, stickers: List<Int>) =
    StickerPack(id, name, stickers.map { MessageContent.Sticker(it.toLong(), packId = id) })
