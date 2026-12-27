package hu.xtn.nova.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import hu.xtn.nova.R
import hu.xtn.nova.data.Chat
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.protocol.media.PhotoOwner
import hu.xtn.nova.ui.components.avatarColor
import hu.xtn.nova.ui.components.initials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Shows chats to Android: the latest ones in its share sheet, and those of notifications as conversations. */
class ChatShortcuts(private val context: Context, private val database: NovaDatabase, private val scope: CoroutineScope) {
    private data class Target(val chat: Chat, val title: String, val photo: ViberPhoto?)

    fun start() = scope.launch {
        database.chats().observeSummaries().map { summaries ->
            summaries.filter { it.chat.isMember && !it.chat.isArchived }.sortedByDescending { it.chat.lastActivityAt }.take(SHARE_TARGETS)
                .map { Target(it.chat, it.chat.title(context, it.contact), it.chat.photo(it.contact)) }
        }.distinctUntilChanged { old, new -> old.map(::look) == new.map(::look) }.collectLatest { targets ->
            delay(SETTLING_MS)
            val shortcuts = targets.mapIndexed { rank, target ->
                shortcut(target.chat, target.title, loadPhoto(context, target.photo)).setRank(rank).build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    /** Lets Android treat the notification of [chat] as a conversation, with its own sound and priority. */
    fun publish(chat: Chat, title: String, photo: Bitmap?) {
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut(chat, title, photo).build())
    }

    fun removeAll() {
        val all = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_CACHED)
        ShortcutManagerCompat.removeLongLivedShortcuts(context, all.map { it.id })
    }

    /** What has to change for the shortcuts to be published again. */
    private fun look(target: Target) = Triple(target.chat.id, target.title, target.photo)

    private fun shortcut(chat: Chat, title: String, photo: Bitmap?) = ShortcutInfoCompat.Builder(context, id(chat.id))
        .setShortLabel(title)
        .setLongLived(true)
        .setIntent(Notifications.chatIntent(context, chat.id))
        .setCategories(setOf(CATEGORY))
        .setIcon(icon(photo, title))

    /** The photo or the initials, with room around them for the shape that is cut out of it. */
    private fun icon(photo: Bitmap?, title: String): IconCompat {
        val icon = createBitmap(ICON_SIDE, ICON_SIDE)
        val canvas = Canvas(icon)
        if (photo != null) {
            val scale = ICON_SIDE * 2 / 3f / photo.width
            val place = Matrix().apply { setScale(scale, scale); postTranslate(ICON_SIDE / 6f, ICON_SIDE / 6f) }
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            paint.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(place) }
            canvas.drawPaint(paint)
        } else {
            canvas.drawColor(avatarColor(title).toArgb())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = ICON_SIDE * 0.24f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            canvas.drawText(initials(title), ICON_SIDE / 2f, (ICON_SIDE - paint.ascent() - paint.descent()) / 2, paint)
        }
        return IconCompat.createWithAdaptiveBitmap(icon)
    }

    companion object {
        private const val PREFIX = "chat-"
        /** Also in res/xml/shortcuts.xml. */
        private const val CATEGORY = "hu.xtn.nova.category.CHAT"
        private const val SHARE_TARGETS = 8
        private const val SETTLING_MS = 1_000L
        private const val ICON_SIDE = 324

        fun id(chatId: Long) = "$PREFIX$chatId"

        /** The chat that was chosen in the share sheet, if [shortcutId] is one of ours. */
        fun chatId(shortcutId: String?): Long? = shortcutId?.removePrefix(PREFIX)?.toLongOrNull()
    }
}

fun Chat.title(context: Context, contact: Contact?): String =
    if (isGroup) title.ifEmpty { context.getString(R.string.group) }
    else contact?.displayName?.ifEmpty { null } ?: context.getString(R.string.unknown_person)

fun Chat.photo(contact: Contact?): ViberPhoto? {
    val id = if (isGroup) iconId else contact?.photoId.orEmpty()
    val owner = if (isCommunity) PhotoOwner.COMMUNITY else if (isGroup) PhotoOwner.GROUP else PhotoOwner.PERSON
    return if (id.isEmpty()) null else ViberPhoto(id, owner)
}

/** A square version of [source], or null if there is none or it takes too long. */
suspend fun loadPhoto(context: Context, source: ViberPhoto?): Bitmap? {
    if (source == null) return null
    val request = ImageRequest.Builder(context).data(source).size(192).allowHardware(false).build()
    val photo = withTimeoutOrNull(PHOTO_PATIENCE_MS) { SingletonImageLoader.get(context).execute(request) }?.image?.toBitmap() ?: return null
    val side = minOf(photo.width, photo.height)
    return Bitmap.createBitmap(photo, (photo.width - side) / 2, (photo.height - side) / 2, side, side)
}

/** Nothing is held back for longer because of a photo. */
private const val PHOTO_PATIENCE_MS = 2_000L
