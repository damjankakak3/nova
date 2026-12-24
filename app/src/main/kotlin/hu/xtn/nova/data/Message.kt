package hu.xtn.nova.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import hu.xtn.nova.protocol.chat.MessageContent
import hu.xtn.nova.protocol.chat.Quote
import kotlinx.coroutines.flow.Flow

enum class MessageStatus { RECEIVED, QUEUED, SENT, DELIVERED, READ, FAILED }

/** The kind of a message's content, for queries. */
enum class MessageType {
    TEXT, PHOTO, VIDEO, VIDEO_NOTE, VOICE, FILE, GIF, STICKER, LOCATION, CONTACT, POLL, CALL, EVENT, UNSUPPORTED, UNREADABLE;

    companion object {
        fun of(content: MessageContent): MessageType = when (content) {
            is MessageContent.Text -> TEXT
            is MessageContent.Photo -> PHOTO
            is MessageContent.Video -> VIDEO
            is MessageContent.VideoNote -> VIDEO_NOTE
            is MessageContent.Voice -> VOICE
            is MessageContent.Document -> FILE
            is MessageContent.Gif -> GIF
            is MessageContent.Sticker -> STICKER
            is MessageContent.Location -> LOCATION
            is MessageContent.SharedContact -> CONTACT
            is MessageContent.Poll -> POLL
            is MessageContent.Call -> CALL
            is MessageContent.Event -> EVENT
            is MessageContent.Unsupported -> UNSUPPORTED
            MessageContent.Unreadable -> UNREADABLE
        }
    }
}

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(Chat::class, ["id"], ["chatId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("chatId", "sentAt", "id"), Index("chatId", "token", unique = true), Index("type"), Index("expiresAt")],
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chatId: Long,
    /** The server's id for this message; null until it has accepted it. */
    val token: Long?,
    /** Null for messages of this account. */
    val senderId: String?,
    val sentAt: Long,
    val content: MessageContent,
    val type: MessageType = MessageType.of(content),
    /** What search and previews use. */
    val text: String = content.plainText(),
    val quote: Quote? = null,
    val status: MessageStatus = MessageStatus.RECEIVED,
    val isForwarded: Boolean = false,
    val editedAt: Long? = null,
    /** Deleted for everyone. The row stays as a placeholder without its content. */
    val isDeleted: Boolean = false,
    /** Deleted for everyone by its sender, but kept here because the user wants that. */
    @ColumnInfo(defaultValue = "0") val isRetracted: Boolean = false,
    /** When the other person's device got it and when they read it; only for sent messages in direct chats. */
    val deliveredAt: Long? = null,
    val readAt: Long? = null,
    val timerSeconds: Int = 0,
    val expiresAt: Long? = null,
    /** Path of the downloaded or sent file, relative to the media directory. */
    val localFile: String? = null,
    /** The small JPEG that came with the message. */
    val thumbnail: ByteArray? = null,
) {
    /** Whether it can be answered with a quote of it. */
    val isQuotable: Boolean
        get() = token != null && !isDeleted && content !is MessageContent.Call && content != MessageContent.Unreadable

    fun withContent(content: MessageContent) = copy(content = content, type = MessageType.of(content), text = content.plainText())

    override fun equals(other: Any?) = other is Message && id == other.id && token == other.token &&
        content == other.content && quote == other.quote && status == other.status && editedAt == other.editedAt &&
        isDeleted == other.isDeleted && expiresAt == other.expiresAt && localFile == other.localFile &&
        isRetracted == other.isRetracted && deliveredAt == other.deliveredAt && readAt == other.readAt

    override fun hashCode() = id.hashCode()
}

fun MessageContent.plainText(): String = when (this) {
    is MessageContent.Text -> text
    is MessageContent.Photo -> caption
    is MessageContent.Video -> caption
    is MessageContent.Document -> file.name
    is MessageContent.Location -> address
    is MessageContent.SharedContact -> name
    is MessageContent.Poll -> question
    is MessageContent.Unsupported -> text
    else -> ""
}

/** One member's reaction. Votes in a poll are reactions to the poll's options. */
@Entity(tableName = "reactions", primaryKeys = ["chatId", "messageToken", "memberId"])
data class Reaction(
    val chatId: Long,
    val messageToken: Long,
    /** Empty for this account. */
    val memberId: String,
    val emoji: String,
    val sentAt: Long,
)

/** The text of a poll's option. It arrives in a hidden message before the poll that refers to it by [token]. */
@Entity(tableName = "poll_options")
data class PollOptionText(@PrimaryKey val token: Long, val text: String)

/** A message as the conversation shows it. */
data class MessageItem(
    @Embedded val message: Message,
    val senderName: String?,
    val senderPhotoId: String?,
)

/** A message together with its chat, for search results, shared media and the call list. */
data class MessageInChat(
    @Embedded val message: Message,
    @Relation(parentColumn = "chatId", entityColumn = "id") val chat: Chat,
)

class StoredFile(val type: MessageType, val localFile: String)

class ReadSender(val senderId: String, val hasTimer: Boolean)

@Dao
interface MessageDao {
    /** Returns -1 when the message is already stored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: Message): Long

    @Update
    suspend fun update(message: Message)

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun find(id: Long): Message?

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observe(id: Long): Flow<Message?>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND token = :token")
    suspend fun findByToken(chatId: Long, token: Long): Message?

    @Query("SELECT * FROM messages WHERE token = :token LIMIT 1")
    suspend fun findByToken(token: Long): Message?

    /** Newest first. */
    @Query(
        """
        SELECT messages.*, COALESCE(NULLIF(contacts.savedName, ''), contacts.name) AS senderName,
            contacts.photoId AS senderPhotoId
        FROM messages LEFT JOIN contacts ON contacts.memberId = messages.senderId
        WHERE chatId = :chatId ORDER BY sentAt DESC, id DESC LIMIT :limit
        """,
    )
    fun observeLatest(chatId: Long, limit: Int): Flow<List<MessageItem>>

    /** Newest first. */
    @Query(
        """
        SELECT messages.*, COALESCE(NULLIF(contacts.savedName, ''), contacts.name) AS senderName, contacts.photoId AS senderPhotoId
        FROM messages LEFT JOIN contacts ON contacts.memberId = messages.senderId
        WHERE chatId = :chatId AND senderId IS NOT NULL AND token > (SELECT readToken FROM chats WHERE id = :chatId)
        ORDER BY sentAt DESC LIMIT :limit
        """,
    )
    suspend fun unread(chatId: Long, limit: Int): List<MessageItem>

    /** Oldest first. */
    @Query("SELECT id FROM messages WHERE chatId = :chatId AND senderId IS NOT NULL AND token > :after ORDER BY sentAt, id")
    suspend fun idsReceivedAfter(chatId: Long, after: Long): List<Long>

    /** Oldest first. */
    @Query(
        """
        SELECT messages.*, COALESCE(NULLIF(contacts.savedName, ''), contacts.name) AS senderName, contacts.photoId AS senderPhotoId
        FROM messages LEFT JOIN contacts ON contacts.memberId = messages.senderId
        WHERE chatId = :chatId ORDER BY sentAt, id
        """,
    )
    suspend fun all(chatId: Long): List<MessageItem>

    /** How many messages are at or after a message, to load as many when jumping to it. */
    @Query(
        """
        SELECT COUNT(*) FROM messages, (SELECT chatId AS c, sentAt AS s FROM messages WHERE id = :id)
        WHERE chatId = c AND sentAt >= s
        """,
    )
    suspend fun countFrom(id: Long): Int

    @Query("SELECT MAX(token) FROM messages WHERE chatId = :chatId AND senderId IS NOT NULL")
    suspend fun latestIncomingToken(chatId: Long): Long?

    @Transaction
    @Query("SELECT * FROM messages WHERE type IN (:types) AND NOT isDeleted ORDER BY sentAt DESC LIMIT :limit")
    fun observeByType(types: List<MessageType>, limit: Int): Flow<List<MessageInChat>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND type IN (:types) AND NOT isDeleted ORDER BY sentAt DESC")
    fun observeMedia(chatId: Long, types: List<MessageType>): Flow<List<Message>>

    /** [pattern] is a LIKE pattern with `\` as the escape character. */
    @Transaction
    @Query("SELECT * FROM messages WHERE text LIKE :pattern ESCAPE '\\' AND NOT isDeleted ORDER BY sentAt DESC LIMIT 200")
    fun search(pattern: String): Flow<List<MessageInChat>>

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: MessageStatus)

    @Query("UPDATE messages SET status = 'FAILED' WHERE status = 'QUEUED'")
    suspend fun giveUpQueued()

    /** A receipt covers everything sent before it. Statuses only move forward. */
    @Query(
        """
        UPDATE messages SET status = :status, deliveredAt = COALESCE(deliveredAt, :at),
            readAt = CASE WHEN :status = 'READ' THEN :at ELSE readAt END
        WHERE chatId = :chatId AND senderId IS NULL AND token <= :token AND status IN (:from)
        """,
    )
    suspend fun advanceStatus(chatId: Long, token: Long, status: MessageStatus, from: List<MessageStatus>, at: Long = System.currentTimeMillis())

    @Query("UPDATE messages SET localFile = :localFile WHERE id = :id")
    suspend fun setLocalFile(id: Long, localFile: String?)

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun updateContent(id: Long, content: MessageContent)

    /** The stickers this account has sent, the last one first. */
    @Query("SELECT content FROM messages WHERE type = 'STICKER' AND senderId IS NULL ORDER BY sentAt DESC LIMIT 200")
    fun observeSentStickers(): Flow<List<MessageContent>>

    @Query("SELECT type, localFile FROM messages WHERE localFile IS NOT NULL")
    suspend fun filesByType(): List<StoredFile>

    /** Forgets the files of received messages. Those can be downloaded again. */
    @Query("UPDATE messages SET localFile = NULL WHERE localFile IS NOT NULL AND senderId IS NOT NULL AND type IN (:types)")
    suspend fun forgetFiles(types: List<MessageType>)

    @Query("SELECT localFile FROM messages WHERE localFile IS NOT NULL")
    suspend fun localFiles(): List<String>

    /** Whose messages were read, for telling them. */
    @Query(
        """
        SELECT senderId, MAX(timerSeconds) > 0 AS hasTimer FROM messages
        WHERE chatId = :chatId AND senderId <> '' AND token > :after AND token <= :upTo GROUP BY senderId
        """,
    )
    suspend fun sendersBetween(chatId: Long, after: Long, upTo: Long): List<ReadSender>

    /** Starts the timer of disappearing messages once they have been read. */
    @Query(
        """
        UPDATE messages SET expiresAt = :now + timerSeconds * 1000
        WHERE chatId = :chatId AND timerSeconds > 0 AND expiresAt IS NULL AND token <= :token
            AND (senderId IS NULL) = :outgoing
        """,
    )
    suspend fun startTimers(chatId: Long, token: Long, outgoing: Boolean, now: Long)

    @Query("SELECT MIN(expiresAt) FROM messages")
    fun observeNextExpiry(): Flow<Long?>

    @Query("DELETE FROM messages WHERE expiresAt <= :now")
    suspend fun deleteExpired(now: Long)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteAll(chatId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReaction(reaction: Reaction)

    @Query("DELETE FROM reactions WHERE chatId = :chatId AND messageToken = :token AND memberId = :memberId")
    suspend fun removeReaction(chatId: Long, token: Long, memberId: String)

    @Query("SELECT * FROM reactions WHERE chatId = :chatId AND messageToken = :token AND memberId = ''")
    suspend fun ownReaction(chatId: Long, token: Long): Reaction?

    @Upsert
    suspend fun putPollOption(option: PollOptionText)

    @Query("SELECT * FROM poll_options WHERE token IN (:tokens)")
    suspend fun pollOptions(tokens: List<Long>): List<PollOptionText>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND type = 'POLL' ORDER BY sentAt DESC LIMIT 20")
    suspend fun latestPolls(chatId: Long): List<Message>

    @Query("SELECT * FROM reactions WHERE chatId = :chatId")
    fun observeReactions(chatId: Long): Flow<List<Reaction>>
}
