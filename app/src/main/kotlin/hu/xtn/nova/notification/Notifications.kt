package hu.xtn.nova.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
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
import hu.xtn.nova.data.Message
import hu.xtn.nova.data.MessageItem
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.media.ViberPhoto
import hu.xtn.nova.ui.MainActivity
import hu.xtn.nova.ui.components.preview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Tells about new messages while their chat is not open. */
class Notifications(
    private val context: Context,
    private val database: NovaDatabase,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val manager = NotificationManagerCompat.from(context)

    /** Chats whose notification has to be brought up to date. */
    private val outdated = MutableStateFlow(emptySet<Long>())

    /** The chat on the screen, which needs no notifications. */
    @Volatile
    var visibleChatId: Long? = null
        set(value) {
            field = value
            value?.let(::cancel)
        }

    fun start(arrivals: Flow<Message>) {
        createChannels(context)
        scope.launch { arrivals.collect { message -> refresh(message.chatId) } }
        scope.launch { database.chats().observeRead().collect { chatIds -> chatIds.forEach(::cancel) } }
        scope.launch {
            outdated.collect { chatIds ->
                if (chatIds.isEmpty()) return@collect
                delay(GATHERING_MS) // many messages arrive at once after having been offline
                outdated.getAndUpdate { emptySet() }.forEach { show(it) }
            }
        }
    }

    private fun refresh(chatId: Long) {
        if (chatId != visibleChatId) outdated.update { it + chatId }
    }

    fun cancel(chatId: Long) {
        manager.cancel(MESSAGE_TAG, chatId.toInt())
        val isLast = manager.activeNotifications.none { it.tag == MESSAGE_TAG && it.id != chatId.toInt() }
        if (isLast) manager.cancel(SUMMARY_ID)
    }

    fun cancelAll() = manager.cancelAll()

    private suspend fun show(chatId: Long) {
        val chat = database.chats().find(chatId) ?: return
        val unread = database.messages().unread(chatId, limit = 8).reversed()
        if (unread.isEmpty() || chatId == visibleChatId || chat.mutedUntil > System.currentTimeMillis() || !isAllowed()) return
        val contact = chat.memberId?.let { database.contacts().find(it) }
        val title = if (chat.isGroup) chat.title.ifEmpty { context.getString(R.string.group) }
        else contact?.displayName?.ifEmpty { null } ?: context.getString(R.string.unknown_person)
        val icon = loadPhoto(if (chat.isGroup) chat.iconId else contact?.photoId.orEmpty())
        publishShortcut(chat, title, icon)
        post(chat, unread, title, icon)
    }

    @SuppressLint("MissingPermission") // checked by the caller
    private suspend fun post(chat: Chat, unread: List<MessageItem>, title: String, icon: Bitmap?) {
        val showsText = settings.settings.value.showsMessagePreviews
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName(context.getString(R.string.you)).build())
            .setGroupConversation(chat.isGroup).setConversationTitle(title.takeIf { chat.isGroup })
        for (item in unread) {
            val photo = if (chat.isGroup) loadPhoto(item.senderPhotoId.orEmpty()) else icon
            val sender = Person.Builder().setKey(item.message.senderId).setName(item.senderName.orEmpty().ifEmpty { title })
                .setIcon(photo?.let(IconCompat::createWithBitmap)).build()
            val text = if (showsText) item.message.preview(context) else context.getString(R.string.new_message)
            style.addMessage(text, item.message.sentAt, sender)
        }
        val id = chat.id.toInt()
        val reply = NotificationCompat.Action.Builder(R.drawable.ic_reply, context.getString(R.string.reply), action(chat.id, NotificationActions.REPLY, isMutable = true))
            .addRemoteInput(RemoteInput.Builder(NotificationActions.TEXT).setLabel(context.getString(R.string.message)).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).setAllowGeneratedReplies(true).build()
        val markRead = NotificationCompat.Action.Builder(R.drawable.ic_done_all, context.getString(R.string.mark_read), action(chat.id, NotificationActions.MARK_READ))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build()
        val notification = NotificationCompat.Builder(context, MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setLargeIcon(icon)
            .setShortcutId(shortcutId(chat.id))
            .setContentIntent(openChat(chat.id))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setWhen(unread.last().message.sentAt)
            .setGroup(MESSAGE_TAG)
            .addAction(reply).addAction(markRead)
            .build()
        manager.notify(MESSAGE_TAG, id, notification)
        manager.notify(SUMMARY_ID, summary())
    }

    private fun summary(): Notification = NotificationCompat.Builder(context, MESSAGES)
        .setSmallIcon(R.drawable.ic_notification)
        .setGroup(MESSAGE_TAG).setGroupSummary(true)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        .setAutoCancel(true)
        .build()

    /** Lets Android treat the notification as a conversation, with its own sound and priority. */
    private fun publishShortcut(chat: Chat, title: String, icon: Bitmap?) {
        val shortcut = ShortcutInfoCompat.Builder(context, shortcutId(chat.id))
            .setShortLabel(title).setLongLived(true).setIntent(chatIntent(context, chat.id))
            .setIcon(icon?.let(IconCompat::createWithBitmap) ?: IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }

    private fun shortcutId(chatId: Long) = "chat-$chatId"

    private fun openChat(chatId: Long) =
        PendingIntent.getActivity(context, chatId.toInt(), chatIntent(context, chatId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(chatId: Long, action: String, isMutable: Boolean = false): PendingIntent {
        val intent = Intent(context, NotificationActions::class.java).setAction(action).setData(Uri.parse("chat:$chatId"))
        val mutability = if (isMutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 0, intent, mutability or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun isAllowed() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private suspend fun loadPhoto(id: String): Bitmap? {
        if (id.isEmpty()) return null
        val request = ImageRequest.Builder(context).data(ViberPhoto(id)).size(192).allowHardware(false).build()
        val result = withTimeoutOrNull(PHOTO_PATIENCE_MS) { SingletonImageLoader.get(context).execute(request) }
        return result?.image?.toBitmap()?.toCircle()
    }

    companion object {
        const val MESSAGES = "messages"
        const val CONNECTION = "connection"
        const val CALLS = "calls"
        const val ONGOING_CALLS = "ongoing_calls"

        private const val MESSAGE_TAG = "messages"
        private const val SUMMARY_ID = 1
        private const val GATHERING_MS = 400L

        /** A message is not held back for longer because of a photo. */
        private const val PHOTO_PATIENCE_MS = 2_000L

        fun createChannels(context: Context) {
            fun channel(id: String, name: Int, importance: Int) =
                NotificationChannelCompat.Builder(id, importance).setName(context.getString(name))
            NotificationManagerCompat.from(context).createNotificationChannelsCompat(
                listOf(
                    channel(MESSAGES, R.string.messages, NotificationManagerCompat.IMPORTANCE_HIGH).build(),
                    // Calls ring by themselves, as the sound has to repeat.
                    channel(CALLS, R.string.tab_calls, NotificationManagerCompat.IMPORTANCE_HIGH).setSound(null, null).build(),
                    channel(ONGOING_CALLS, R.string.ongoing_calls, NotificationManagerCompat.IMPORTANCE_LOW).setShowBadge(false).build(),
                    channel(CONNECTION, R.string.background_connection, NotificationManagerCompat.IMPORTANCE_MIN).setShowBadge(false).build(),
                ),
            )
        }

        fun chatIntent(context: Context, chatId: Long): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("nova:chat/$chatId"), context, MainActivity::class.java)
    }
}

private fun Bitmap.toCircle(): Bitmap {
    val side = minOf(width, height)
    val square = Bitmap.createBitmap(this, (width - side) / 2, (height - side) / 2, side, side)
    val circle = createBitmap(side, side)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    Canvas(circle).drawCircle(side / 2f, side / 2f, side / 2f, paint)
    return circle
}
