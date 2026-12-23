package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.media.MediaKey

/**
 * Everything a message carries besides its addressing, as the fields the protocol has for it. It is the
 * same for direct and group chats; `MessageCodec` turns it into a [MessageContent] and back.
 */
data class WireContent(
    val mediaType: Int = 0,
    val clientMediaType: Long = 0,
    val text: String = "",
    /** The message's JSON metadata ("MsgInfo"). */
    val info: String = "",
    /** Where an uploaded file is: senders know its object id, receivers its download id and bucket. */
    val objectId: Long = 0,
    val downloadId: String = "",
    val bucket: String = "",
    val mediaKey: MediaKey? = null,
    /** Seconds for voice messages in groups, milliseconds otherwise. */
    val duration: Long = 0,
    val latitude: Int = 0,
    val longitude: Int = 0,
    /** A small JPEG that travels inside the message. */
    val thumbnail: ByteArray = ByteArray(0),
    val mediaExtra: String = "",
    val messageExtra: String = "",
    val extraFlags: Long = 0,
    /** Group messages tell the server whom they reply to and mention, so that it can notify them. */
    val repliedMemberId: String = "",
    val mentionedMemberIds: List<String> = emptyList(),
) {
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}
