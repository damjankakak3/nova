package hu.xtn.nova.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A direct chat has a [memberId], a group or community a [groupId]. */
@Entity(tableName = "chats", indices = [Index("memberId", unique = true), Index("groupId", unique = true)])
data class Chat(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val memberId: String? = null,
    val groupId: Long? = null,
    /** Communities are public groups without end-to-end encryption. */
    val isCommunity: Boolean = false,
    /** The group's name. Direct chats show the contact's name instead. */
    val title: String = "",
    val iconId: String = "",
    /** False after leaving the group or being removed from it. */
    val isMember: Boolean = true,
    val lastActivityAt: Long = 0,
    /** Messages up to this token have been read on one of this account's devices. */
    val readToken: Long = 0,
    /** The part of [readToken] the server has been told about. */
    val reportedReadToken: Long = 0,
    val isMarkedUnread: Boolean = false,
    val pinnedAt: Long? = null,
    /** [Long.MAX_VALUE] mutes until it is turned off. */
    val mutedUntil: Long = 0,
    val isArchived: Boolean = false,
    val draft: String = "",
    /** What the user wrote down about the person or group. It stays on this phone. */
    @ColumnInfo(defaultValue = "") val note: String = "",
    /** New messages disappear this long after they are read; 0 keeps them. */
    val timerSeconds: Int = 0,
) {
    val isGroup: Boolean get() = groupId != null
}

/** A row of the chat list. */
data class ChatSummary(
    @Embedded val chat: Chat,
    @Embedded(prefix = "contact_") val contact: Contact?,
    @Embedded(prefix = "last_") val lastMessage: Message?,
    val lastSenderName: String?,
    val unreadCount: Int,
)

@Dao
interface ChatDao {
    @Insert
    suspend fun insert(chat: Chat): Long

    @Update
    suspend fun update(chat: Chat)

    @Query("SELECT * FROM chats WHERE id = :id")
    suspend fun find(id: Long): Chat?

    @Query("SELECT * FROM chats WHERE id = :id")
    fun observe(id: Long): Flow<Chat?>

    @Query("UPDATE chats SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String)

    @Query("SELECT * FROM chats WHERE memberId = :memberId")
    suspend fun findDirect(memberId: String): Chat?

    @Query("SELECT * FROM chats WHERE groupId = :groupId")
    suspend fun findGroup(groupId: Long): Chat?

    @Query("SELECT * FROM chats WHERE groupId IS NOT NULL AND isMember")
    suspend fun joinedGroups(): List<Chat>

    @Transaction
    suspend fun direct(memberId: String): Chat =
        findDirect(memberId) ?: Chat(memberId = memberId).let { it.copy(id = insert(it)) }

    @Transaction
    suspend fun group(groupId: Long): Chat =
        findGroup(groupId) ?: Chat(groupId = groupId).let { it.copy(id = insert(it)) }

    @Query(
        """
        SELECT chats.*,
            contacts.memberId AS contact_memberId, contacts.encryptedId AS contact_encryptedId,
            contacts.phone AS contact_phone, contacts.name AS contact_name,
            contacts.savedName AS contact_savedName, contacts.photoId AS contact_photoId,
            contacts.isBlocked AS contact_isBlocked,
            last.id AS last_id, last.chatId AS last_chatId, last.token AS last_token, last.senderId AS last_senderId,
            last.sentAt AS last_sentAt, last.type AS last_type, last.text AS last_text, last.content AS last_content,
            last.quote AS last_quote, last.status AS last_status, last.isForwarded AS last_isForwarded,
            last.editedAt AS last_editedAt, last.isDeleted AS last_isDeleted, last.isRetracted AS last_isRetracted,
            last.deliveredAt AS last_deliveredAt, last.readAt AS last_readAt, last.timerSeconds AS last_timerSeconds,
            last.expiresAt AS last_expiresAt, last.localFile AS last_localFile, last.thumbnail AS last_thumbnail,
            COALESCE(NULLIF(sender.savedName, ''), sender.name) AS lastSenderName,
            (SELECT COUNT(*) FROM messages
                WHERE messages.chatId = chats.id AND senderId IS NOT NULL AND token > chats.readToken
                AND NOT isDeleted AND type != 'EVENT') AS unreadCount
        FROM chats
        LEFT JOIN contacts ON contacts.memberId = chats.memberId
        LEFT JOIN messages AS last ON last.id =
            (SELECT id FROM messages WHERE chatId = chats.id ORDER BY sentAt DESC, id DESC LIMIT 1)
        LEFT JOIN contacts AS sender ON sender.memberId = last.senderId
        WHERE last.id IS NOT NULL OR chats.groupId IS NOT NULL OR chats.draft != ''
        ORDER BY chats.pinnedAt IS NULL, chats.pinnedAt DESC, chats.lastActivityAt DESC
        """,
    )
    fun observeSummaries(): Flow<List<ChatSummary>>

    @Query("UPDATE chats SET lastActivityAt = MAX(lastActivityAt, :at), isArchived = isArchived AND mutedUntil > :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long)

    @Query("UPDATE chats SET readToken = MAX(readToken, :token), isMarkedUnread = 0 WHERE id = :id")
    suspend fun markRead(id: Long, token: Long)

    /** Chats that were read here without the server knowing yet. */
    @Query("SELECT * FROM chats WHERE readToken > reportedReadToken")
    fun observeUnreportedReads(): Flow<List<Chat>>

    @Query("UPDATE chats SET reportedReadToken = MAX(reportedReadToken, :token) WHERE id = :id")
    suspend fun setReadReported(id: Long, token: Long)

    @Query("UPDATE chats SET isMarkedUnread = 1 WHERE id = :id")
    suspend fun markUnread(id: Long)

    /** The chats without unread messages. */
    @Query(
        """
        SELECT id FROM chats WHERE NOT EXISTS (
            SELECT 1 FROM messages WHERE chatId = chats.id AND senderId IS NOT NULL AND token > readToken
        )
        """,
    )
    fun observeRead(): Flow<List<Long>>

    @Query("UPDATE chats SET draft = :draft WHERE id = :id")
    suspend fun setDraft(id: Long, draft: String)

    @Query("UPDATE chats SET pinnedAt = :pinnedAt WHERE id = :id")
    suspend fun setPinned(id: Long, pinnedAt: Long?)

    @Query("UPDATE chats SET mutedUntil = :until WHERE id = :id")
    suspend fun setMuted(id: Long, until: Long)

    @Query("UPDATE chats SET isArchived = :isArchived WHERE id = :id")
    suspend fun setArchived(id: Long, isArchived: Boolean)

    @Query("UPDATE chats SET title = :title WHERE id = :id")
    suspend fun setTitle(id: Long, title: String)

    @Query("UPDATE chats SET isMember = :isMember WHERE id = :id")
    suspend fun setIsMember(id: Long, isMember: Boolean)

    @Query("UPDATE chats SET timerSeconds = :seconds WHERE id = :id")
    suspend fun setTimer(id: Long, seconds: Int)

    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun delete(id: Long)
}
