package hu.xtn.nova.ui.components

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.ui.graphics.vector.ImageVector
import hu.xtn.nova.R
import hu.xtn.nova.data.Message
import hu.xtn.nova.protocol.chat.EventKind
import hu.xtn.nova.protocol.chat.MessageContent

/** What a message is about in one line, for lists, quotes and notifications. */
fun MessageContent.preview(context: Context): String {
    fun or(text: String, label: Int) = formatted(text).text.ifBlank { context.getString(label) }
    return when (this) {
        is MessageContent.Text -> formatted(text).text
        is MessageContent.Photo -> or(caption, R.string.photo)
        is MessageContent.Video -> or(caption, R.string.video)
        is MessageContent.VideoNote -> context.getString(R.string.video_note)
        is MessageContent.Voice -> context.getString(R.string.voice_message) + " " + formatDuration(durationMs)
        is MessageContent.Document -> file.name.ifBlank { context.getString(R.string.file) }
        is MessageContent.Gif -> context.getString(R.string.gif)
        is MessageContent.Sticker -> context.getString(R.string.sticker)
        is MessageContent.Location -> or(address, R.string.location)
        is MessageContent.SharedContact -> or(name, R.string.contact)
        is MessageContent.Poll -> or(question, R.string.poll)
        is MessageContent.Call -> context.getString(if (isVideo) R.string.video_call else R.string.voice_call)
        is MessageContent.Event -> context.getString(R.string.chat_changed)
        is MessageContent.Unsupported -> or(text, R.string.unsupported_message)
        MessageContent.Unreadable -> context.getString(R.string.unreadable_message)
    }
}

fun Message.preview(context: Context): String =
    if (isDeleted) context.getString(R.string.deleted_message) else content.preview(context)

/** An icon for content that a preview only names. */
val MessageContent.icon: ImageVector?
    get() = when (this) {
        is MessageContent.Photo -> Icons.Outlined.Photo
        is MessageContent.Video, is MessageContent.VideoNote -> Icons.Outlined.Videocam
        is MessageContent.Voice -> Icons.Outlined.Mic
        is MessageContent.Document -> Icons.AutoMirrored.Outlined.InsertDriveFile
        is MessageContent.Gif -> Icons.Outlined.Gif
        is MessageContent.Sticker -> Icons.Outlined.EmojiEmotions
        is MessageContent.Location -> Icons.Outlined.Place
        is MessageContent.SharedContact -> Icons.Outlined.Person
        is MessageContent.Poll -> Icons.Outlined.BarChart
        is MessageContent.Call -> Icons.Outlined.Call
        else -> null
    }

/** Describes what happened to a chat. [actor] is null for this account; [nameOf] finds the names of the others. */
fun MessageContent.Event.describe(context: Context, actor: String?, nameOf: (memberId: String) -> String): String {
    val who = actor ?: context.getString(R.string.you)
    val whom = memberIds.joinToString { nameOf(it) }
    fun line(byOwner: Int, byOther: Int, vararg values: Any) =
        if (actor == null) context.getString(byOwner, *values) else context.getString(byOther, who, *values)
    return when (kind) {
        EventKind.GROUP_CREATED -> line(R.string.event_created_own, R.string.event_created)
        EventKind.GROUP_RENAMED -> line(R.string.event_renamed_own, R.string.event_renamed, value)
        EventKind.GROUP_ICON_CHANGED -> line(R.string.event_icon_own, R.string.event_icon)
        EventKind.MEMBERS_ADDED -> line(R.string.event_added_own, R.string.event_added, whom)
        EventKind.MEMBERS_REMOVED -> line(R.string.event_removed_own, R.string.event_removed, whom)
        EventKind.MEMBER_LEFT -> context.getString(R.string.event_left, whom.ifEmpty { who })
        EventKind.ROLE_CHANGED -> context.getString(R.string.event_role, whom)
        EventKind.TIMER_CHANGED -> {
            val seconds = value.toIntOrNull() ?: 0
            if (seconds == 0) line(R.string.event_timer_off_own, R.string.event_timer_off)
            else line(R.string.event_timer_own, R.string.event_timer, formatTimer(context, seconds))
        }
        EventKind.SCREENSHOT_TAKEN -> line(R.string.event_screenshot_own, R.string.event_screenshot)
        EventKind.SAFETY_NUMBER_CHANGED -> context.getString(R.string.event_safety_number, who)
    }
}

/** The time after which messages disappear, such as "1 day". */
fun formatTimer(context: Context, seconds: Int): String {
    val (unit, length) = listOf(R.plurals.days to 86_400, R.plurals.hours to 3_600, R.plurals.minutes to 60)
        .firstOrNull { seconds >= it.second } ?: (R.plurals.seconds to 1)
    return context.resources.getQuantityString(unit, seconds / length, seconds / length)
}
