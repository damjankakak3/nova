package hu.xtn.nova.chat

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import hu.xtn.nova.R
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.ui.components.preview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Writes a chat into a text file, one message after the other, and returns an address other apps can read it at. */
suspend fun exportChat(context: Context, database: NovaDatabase, chatId: Long, title: String): Uri = withContext(Dispatchers.IO) {
    val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
    val file = File(context.cacheDir, "shared").apply { mkdirs() }.resolve(title.replace(Regex("""[\\/:*?"<>|]"""), "_") + ".txt")
    file.bufferedWriter().use { output ->
        for (item in database.messages().all(chatId)) {
            if (item.message.content is MessageContent.Event) continue
            val sender = if (item.message.senderId == null) context.getString(R.string.you)
            else item.senderName.orEmpty().ifEmpty { context.getString(R.string.unknown_person) }
            output.appendLine("[${time.format(Instant.ofEpochMilli(item.message.sentAt))}] $sender: ${item.message.preview(context)}")
        }
    }
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
