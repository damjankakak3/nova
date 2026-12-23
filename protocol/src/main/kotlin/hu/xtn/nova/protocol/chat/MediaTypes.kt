package hu.xtn.nova.protocol.chat

/** What kind of message it is, as far as servers and old clients need to know. */
internal object MediaType {
    const val TEXT = 0
    const val PHOTO = 1
    const val OLD_VOICE = 2
    const val VIDEO = 3
    const val STICKER = 4
    const val LOCATION = 5
    const val ANIMATED_STICKER = 6
    /** A card made of cells, such as a link with a preview. */
    const val CARD = 7
    const val LINK = 8
    const val CONTACT = 9
    const val FILE = 10
    const val BOT_CARD = 12
    const val OLD_VIDEO_NOTE = 14
}

/** The finer distinction that newer clients make. */
internal object ClientMediaType {
    const val VIDEO_NOTE = 103L
    const val VOICE = 104L
    const val POLL = 105L
    const val EMOTICON = 107L
    const val CUSTOM_STICKER = 109L
    const val GIF = 110L
}

/** Coordinates are sent in units of 1e-7 degrees. */
internal const val DEGREE = 1e7
