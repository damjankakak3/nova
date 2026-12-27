package hu.xtn.nova.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.e2e.PreKey
import kotlinx.coroutines.flow.Flow

/** A pre-key handed to the server. It is deleted once a peer has used it. */
@Entity(tableName = "pre_keys")
class StoredPreKey(
    /** The public key in hexadecimal, by which peers refer to it. */
    @PrimaryKey val publicKey: String,
    val privateKey: ByteArray,
    val ratchetPrivateKey: ByteArray,
) {
    fun toPreKey() = PreKey(KeyPair(privateKey), KeyPair(ratchetPrivateKey))

    companion object {
        fun of(preKey: PreKey) =
            StoredPreKey(preKey.key.public.toHex(), preKey.key.private, preKey.ratchet.private)
    }
}

/** The identity key a member's devices share. It changes when they reinstall Viber. */
@Entity(tableName = "peer_identities")
class PeerIdentity(
    @PrimaryKey val memberId: String,
    val identityKey: ByteArray,
    /** Set after comparing safety numbers, cleared when the key changes. */
    val isVerified: Boolean = false,
)

/** An encrypted session with one device of a member. */
@Entity(tableName = "peer_sessions", primaryKeys = ["memberId", "sessionId"])
class StoredSession(
    val memberId: String,
    val sessionId: Long,
    val state: ByteArray,
    /** The token of the message that started it. All messages encrypted in the session have a higher one. */
    @ColumnInfo(defaultValue = "0") val startToken: Long,
)

/** The part of a [StoredSession] that changes with every message. */
class SessionState(val memberId: String, val sessionId: Long, val state: ByteArray)

@Entity(tableName = "group_keys")
class StoredGroupKey(@PrimaryKey val groupId: Long, val state: ByteArray)

/** Someone with whom messages are encrypted, and with how many of their devices. */
class SecuredContact(@Embedded val contact: Contact, val isVerified: Boolean, val devices: Int)

@Dao
interface KeyDao {
    @Insert
    suspend fun addPreKeys(preKeys: List<StoredPreKey>)

    @Query("SELECT * FROM pre_keys")
    suspend fun allPreKeys(): List<StoredPreKey>

    @Query("SELECT * FROM pre_keys WHERE publicKey = :publicKey")
    suspend fun preKey(publicKey: String): StoredPreKey?

    @Query("DELETE FROM pre_keys WHERE publicKey = :publicKey")
    suspend fun deletePreKey(publicKey: String)

    @Query("DELETE FROM pre_keys")
    suspend fun deleteAllPreKeys()

    @Query("SELECT * FROM peer_identities WHERE memberId = :memberId")
    suspend fun identity(memberId: String): PeerIdentity?

    @Query("SELECT * FROM peer_identities WHERE memberId = :memberId")
    fun observeIdentity(memberId: String): Flow<PeerIdentity?>

    @Query("UPDATE peer_identities SET isVerified = :isVerified WHERE memberId = :memberId")
    suspend fun setVerified(memberId: String, isVerified: Boolean)

    @Upsert
    suspend fun putIdentity(identity: PeerIdentity)

    @Query("SELECT * FROM peer_sessions WHERE memberId = :memberId")
    suspend fun sessions(memberId: String): List<StoredSession>

    @Query("SELECT * FROM peer_sessions WHERE memberId = :memberId AND sessionId = :sessionId")
    suspend fun session(memberId: String, sessionId: Long): StoredSession?

    @Upsert
    suspend fun putSessions(sessions: List<StoredSession>)

    @Update(entity = StoredSession::class)
    suspend fun updateSessions(states: List<SessionState>)

    @Query("DELETE FROM peer_sessions WHERE memberId = :memberId AND sessionId = :sessionId AND startToken < :token")
    suspend fun deleteSessionStartedBefore(token: Long, memberId: String, sessionId: Long)

    @Query("DELETE FROM peer_sessions WHERE memberId = :memberId AND sessionId IN (:sessionIds)")
    suspend fun deleteSessions(memberId: String, sessionIds: List<Long>)

    @Query("DELETE FROM peer_sessions")
    suspend fun deleteAllSessions()

    @Query("SELECT * FROM group_keys WHERE groupId = :groupId")
    suspend fun groupKey(groupId: Long): StoredGroupKey?

    @Query("SELECT * FROM group_keys WHERE groupId = :groupId")
    fun observeGroupKey(groupId: Long): Flow<StoredGroupKey?>

    @Upsert
    suspend fun putGroupKey(key: StoredGroupKey)

    @Query("SELECT COUNT(*) FROM pre_keys")
    fun observePreKeyCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM group_keys")
    fun observeGroupKeyCount(): Flow<Int>

    @Query(
        """
        SELECT contacts.*, peer_identities.isVerified AS isVerified,
            (SELECT COUNT(*) FROM peer_sessions WHERE peer_sessions.memberId = contacts.memberId) AS devices
        FROM peer_identities JOIN contacts ON contacts.memberId = peer_identities.memberId
        ORDER BY COALESCE(NULLIF(savedName, ''), name) COLLATE NOCASE
        """,
    )
    fun observeSecured(): Flow<List<SecuredContact>>
}

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): String = toHexString()
