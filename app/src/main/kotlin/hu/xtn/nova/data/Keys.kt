package hu.xtn.nova.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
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
class StoredSession(val memberId: String, val sessionId: Long, val state: ByteArray)

@Entity(tableName = "group_keys")
class StoredGroupKey(@PrimaryKey val groupId: Long, val state: ByteArray)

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

    @Query("DELETE FROM peer_sessions WHERE memberId = :memberId AND sessionId IN (:sessionIds)")
    suspend fun deleteSessions(memberId: String, sessionIds: List<Long>)

    @Query("SELECT * FROM group_keys WHERE groupId = :groupId")
    suspend fun groupKey(groupId: Long): StoredGroupKey?

    @Query("SELECT * FROM group_keys WHERE groupId = :groupId")
    fun observeGroupKey(groupId: Long): Flow<StoredGroupKey?>

    @Upsert
    suspend fun putGroupKey(key: StoredGroupKey)
}

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): String = toHexString()
