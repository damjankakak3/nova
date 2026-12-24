package hu.xtn.nova.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A person on Viber. The server names people by member id, by encrypted member id or by phone number,
 * depending on the message; everything stored here uses [memberId] (see `ContactService.resolve`).
 */
@Entity(tableName = "contacts", indices = [Index("encryptedId"), Index("phone")])
data class Contact(
    @PrimaryKey val memberId: String,
    val encryptedId: String = "",
    /** In international format with a leading +. */
    val phone: String = "",
    /** The name this person chose. */
    val name: String = "",
    /** The name in this phone's address book. */
    val savedName: String = "",
    val photoId: String = "",
    val isBlocked: Boolean = false,
) {
    val displayName: String get() = savedName.ifEmpty { name }.ifEmpty { phone }
}

enum class GroupRole { MEMBER, ADMIN, OWNER }

@Entity(
    tableName = "group_members",
    primaryKeys = ["chatId", "memberId"],
    foreignKeys = [ForeignKey(Chat::class, ["id"], ["chatId"], onDelete = ForeignKey.CASCADE)],
)
data class GroupMember(val chatId: Long, val memberId: String, val role: GroupRole = GroupRole.MEMBER)

data class MemberWithContact(
    val memberId: String,
    val role: GroupRole,
    val name: String?,
    val photoId: String?,
)

@Dao
interface ContactDao {
    @Upsert
    suspend fun put(contacts: List<Contact>)

    @Query("SELECT * FROM contacts WHERE memberId = :memberId")
    suspend fun find(memberId: String): Contact?

    @Query("SELECT * FROM contacts WHERE memberId = :memberId")
    fun observe(memberId: String): Flow<Contact?>

    /** Finds a person by any of their ids. */
    @Query("SELECT * FROM contacts WHERE memberId = :id OR encryptedId = :id OR phone = :id LIMIT 1")
    suspend fun findByAnyId(id: String): Contact?

    /** People on Viber who are in the address book or have a chat with this account. */
    @Query(
        """
        SELECT * FROM contacts
        WHERE savedName != '' OR (name != '' AND memberId IN (SELECT memberId FROM chats WHERE memberId IS NOT NULL))
        ORDER BY COALESCE(NULLIF(savedName, ''), name) COLLATE LOCALIZED
        """,
    )
    fun observeKnown(): Flow<List<Contact>>

    @Query("SELECT * FROM contacts")
    suspend fun all(): List<Contact>

    @Query("UPDATE contacts SET isBlocked = :isBlocked WHERE memberId = :memberId")
    suspend fun setBlocked(memberId: String, isBlocked: Boolean)

    @Upsert
    suspend fun putMembers(members: List<GroupMember>)

    @Query("SELECT * FROM group_members WHERE chatId = :chatId")
    suspend fun members(chatId: Long): List<GroupMember>

    @Query(
        """
        SELECT group_members.memberId, role, COALESCE(NULLIF(savedName, ''), NULLIF(name, ''), phone) AS name, photoId
        FROM group_members LEFT JOIN contacts ON contacts.memberId = group_members.memberId
        WHERE chatId = :chatId ORDER BY role = 'MEMBER', name COLLATE LOCALIZED
        """,
    )
    fun observeMembers(chatId: Long): Flow<List<MemberWithContact>>

    @Query("DELETE FROM group_members WHERE chatId = :chatId AND memberId IN (:memberIds)")
    suspend fun removeMembers(chatId: Long, memberIds: List<String>)

    @Query("DELETE FROM group_members WHERE chatId = :chatId")
    suspend fun removeAllMembers(chatId: Long)
}
