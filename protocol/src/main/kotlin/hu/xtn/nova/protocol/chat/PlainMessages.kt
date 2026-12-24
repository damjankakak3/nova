package hu.xtn.nova.protocol.chat

import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.acceptedAt
import hu.xtn.nova.protocol.wire.frame
import hu.xtn.nova.protocol.wire.requireSendable

private const val FROM_OWN_DEVICE = 0x10L

/** A direct message without encryption. Only bots and Viber itself still send those. */
class PlainDirectMessage(
    val token: Long,
    val memberId: String,
    val senderName: String,
    val sentAtMs: Long,
    val timerSeconds: Int,
    val isFromOwnDevice: Boolean,
    val content: WireContent,
) {
    companion object {
        const val TYPE = 75

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val memberId = string()
            skip(20) // udid
            val token = u64()
            val text = string()
            val sentAtMs = acceptedAt(token, time())
            val flags = u32()
            u32OrDefault() // sender's sequence
            val longitude = u32OrDefault().toInt()
            val latitude = u32OrDefault().toInt()
            val mediaType = u8OrDefault()
            val bucket = stringOrDefault()
            val downloadId = stringOrDefault()
            val thumbnail = if (hasMore) bytes() else ByteArray(0)
            val senderName = stringOrDefault()
            u64OrDefault() // server time
            val duration = u32OrDefault()
            u32OrDefault() // upload duration
            val info = stringOrDefault()
            u16OrDefault() // chat type
            val timerSeconds = u32OrDefault().toInt()
            PlainDirectMessage(
                token, memberId, senderName, sentAtMs, timerSeconds, flags and FROM_OWN_DEVICE != 0L,
                WireContent(
                    mediaType, text = text, info = info, downloadId = downloadId, bucket = bucket, duration = duration,
                    latitude = latitude, longitude = longitude, thumbnail = thumbnail,
                ),
            )
        }
    }
}

/** A message in a community, or in a group that has no key yet. */
class PlainGroupMessage(
    val groupId: Long,
    val groupName: String,
    val token: Long,
    val senderId: String,
    val senderName: String,
    val sentAtMs: Long,
    val timerSeconds: Int,
    val isFromOwnDevice: Boolean,
    val content: WireContent,
) {
    companion object {
        const val TYPE = 101

        fun read(body: ByteArray) = with(ByteReader(body)) {
            skip(20) // udid
            val groupId = u64()
            val groupName = string()
            val token = u64()
            val senderId = string()
            val text = string()
            val sentAtMs = acceptedAt(token, time())
            val flags = u32()
            u32() // sender's sequence
            val senderName = string()
            u64OrDefault() // server time
            val longitude = u32OrDefault().toInt()
            val latitude = u32OrDefault().toInt()
            val mediaType = u8OrDefault()
            val bucket = stringOrDefault()
            val downloadId = stringOrDefault()
            val thumbnail = if (hasMore) bytes() else ByteArray(0)
            val duration = u32OrDefault()
            u32OrDefault() // upload duration
            val info = stringOrDefault()
            u32OrDefault() // number of the message in a community
            u16OrDefault() // chat type
            val timerSeconds = u32OrDefault().toInt()
            PlainGroupMessage(
                groupId, groupName, token, senderId, senderName, sentAtMs, timerSeconds, flags and FROM_OWN_DEVICE != 0L,
                WireContent(
                    mediaType, text = text, info = info, downloadId = downloadId, bucket = bucket, duration = duration,
                    latitude = latitude, longitude = longitude, thumbnail = thumbnail,
                ),
            )
        }
    }
}

/** A message to a community, which everybody may read. Encrypted groups refuse it. Answered by a `SendReply`. */
fun plainGroupMessage(
    udid: ByteArray,
    groupId: Long,
    sequence: Long,
    content: WireContent,
    sentAtMs: Long,
): Frame = frame(99) {
    raw(udid)
    u64(groupId)
    u32(sequence)
    string(content.text)
    u64(sentAtMs / 1000)
    i32(content.longitude)
    i32(content.latitude)
    u8(content.mediaType)
    u64(content.objectId)
    bytes(ByteArray(0)) // the size limit of the small thumbnail is too low to be useful
    u8(0) // flags
    bytes(content.thumbnail)
    u32(content.duration)
    u32(0) // upload duration
    string(content.info)
    string(content.downloadId)
    string(content.bucket)
    u16(0) // chat type
    u32(0) // no timer
    u64(content.extraFlags)
    u64(content.clientMediaType)
    string(content.mediaExtra)
    string(content.repliedMemberId)
    list(content.mentionedMemberIds) { string(it) }
    string(content.messageExtra)
    u64(0) // not scheduled
    u32(0) // not a comment
}.requireSendable()
