package hu.xtn.nova.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import hu.xtn.nova.protocol.chat.Mention
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Something this device still has to tell the server about a chat. */
@Serializable
sealed interface PendingAction {
    /** Send the stored message, after uploading its file if it has one. */
    @Serializable
    data class SendMessage(val messageId: Long) : PendingAction

    /** Send one option of a stored poll. The poll itself follows when all options have a token. */
    @Serializable
    data class SendPollOption(val messageId: Long, val index: Int) : PendingAction

    /** Send the stored message again for someone who could not read it. */
    @Serializable
    data class Resend(val messageId: Long) : PendingAction

    /** Vote for the option of a group's poll, or take the vote back. */
    @Serializable
    data class Vote(val pollSenderId: String, val optionToken: Long, val isChosen: Boolean) : PendingAction

    @Serializable
    data class Edit(val token: Long, val text: String, val mentions: List<Mention> = emptyList()) : PendingAction

    /** Null removes the reaction. [previous] is what the server knows until then. */
    @Serializable
    data class React(val token: Long, val emoji: String?, val previous: String?) : PendingAction

    @Serializable
    data class SetTimer(val seconds: Int) : PendingAction

    @Serializable
    data class Delete(val token: Long) : PendingAction
}

@Entity(
    tableName = "outbox",
    foreignKeys = [ForeignKey(Chat::class, ["id"], ["chatId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("chatId")],
)
class OutboxEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chatId: Long,
    val action: PendingAction,
    /** False while the message's file is being uploaded. Other messages may overtake it meanwhile. */
    val isReady: Boolean = true,
    val sequence: Long = 0,
    /** The finished message. Encrypting again would use up another key, so it is kept until answered. */
    val packetType: Int? = null,
    val packet: ByteArray? = null,
)

@Dao
interface OutboxDao {
    @Insert
    suspend fun add(entry: OutboxEntry): Long

    @Query("SELECT DISTINCT chatId FROM outbox WHERE isReady")
    fun observeWaitingChats(): Flow<List<Long>>

    @Query("SELECT COUNT(*) FROM outbox")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM outbox WHERE chatId = :chatId AND isReady ORDER BY id LIMIT 1")
    suspend fun next(chatId: Long): OutboxEntry?

    @Query("SELECT * FROM outbox WHERE NOT isReady ORDER BY id")
    fun observeUploads(): Flow<List<OutboxEntry>>

    @Query("UPDATE outbox SET isReady = 1 WHERE id = :id")
    suspend fun setReady(id: Long)

    @Query("UPDATE outbox SET sequence = :sequence, packetType = :packetType, packet = :packet WHERE id = :id")
    suspend fun setPacket(id: Long, sequence: Long, packetType: Int?, packet: ByteArray?)

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun remove(id: Long)

    @Query("DELETE FROM outbox")
    suspend fun removeAll()
}
