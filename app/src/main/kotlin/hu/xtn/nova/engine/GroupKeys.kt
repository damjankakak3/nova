package hu.xtn.nova.engine

import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.StoredGroupKey
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.crypto.DecryptionFailed
import hu.xtn.nova.protocol.e2e.GroupKey
import hu.xtn.nova.protocol.e2e.GroupSecret
import hu.xtn.nova.protocol.e2e.IncomingGroupName
import hu.xtn.nova.protocol.e2e.IncomingGroupSecret
import hu.xtn.nova.protocol.e2e.PeerSession
import hu.xtn.nova.protocol.e2e.SealedGroupSecret
import hu.xtn.nova.protocol.e2e.requestGroupKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** The keys of encrypted groups. Members get them from each other; the server only passes them on. */
class GroupKeys(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val keyExchange: KeyExchange,
    private val scope: CoroutineScope,
) {
    private val keys = database.keys()
    private val requests = Cooldown(60_000)

    suspend fun find(groupId: Long): GroupKey? = keys.groupKey(groupId)?.let { GroupKey.decode(it.state) }

    suspend fun store(groupId: Long, key: GroupKey) = keys.putGroupKey(StoredGroupKey(groupId, key.encode()))

    /** Stores a new key next to what is known of the old one. Call it inside a transaction. */
    suspend fun add(groupId: Long, key: GroupKey) = store(groupId, find(groupId)?.merge(key) ?: key)

    /** Has a member send the group's key, which is missing here or does not fit. */
    fun request(groupId: Long) {
        if (!requests.tryUse(groupId)) return
        Log.i("Nova", "asking the members for the key of group $groupId")
        scope.launch { runCatchingNetwork { client.send(requestGroupKey(groupId)) } }
    }

    /** Requests the group's key and waits until a member has sent it. */
    suspend fun await(groupId: Long) {
        request(groupId)
        withTimeoutOrNull(KEY_TIMEOUT_MS) { keys.observeGroupKey(groupId).first { it != null } }
            ?: throw IOException("no member has sent the group's key")
    }

    /** Stores a key that [memberId] sent and returns the group's name. Call it inside a transaction. */
    suspend fun receive(groupId: Long, memberId: String, sealed: IncomingGroupSecret): String {
        val session = keys.session(memberId, sealed.sessionId) ?: throw DecryptionFailed("no session with the sender of a key")
        val opened = sealed.open(PeerSession.decode(session.state))
        keyExchange.store(memberId, listOf(opened.session))
        add(groupId, opened.secret.key)
        Log.i("Nova", "a member sent the key of group $groupId")
        return opened.secret.groupName
    }

    /** Decrypts a group's new name. Call it inside a transaction. */
    suspend fun openName(groupId: Long, sealed: IncomingGroupName): String {
        val (key, name) = sealed.open(find(groupId) ?: throw DecryptionFailed("no key for the group's name"))
        store(groupId, key)
        return name
    }

    /** Encrypts a group's key and name for those of [memberIds] who can be reached, and for this account's other devices. */
    suspend fun seal(secret: GroupSecret, memberIds: Collection<String>): SealedGroupSecret {
        for (memberId in memberIds) {
            try {
                keyExchange.sessions(memberId)
            } catch (failure: PeerUnreachable) {
                Log.i("Nova", "a member gets no key", failure)
            }
        }
        return database.withTransaction {
            val sessions = (memberIds + account.memberId).associateWith { keyExchange.known(it) }.filterValues { it.isNotEmpty() }
            SealedGroupSecret.seal(secret, sessions, account.memberId).also { sealed ->
                sealed.sessions.forEach { (memberId, advanced) -> keyExchange.store(memberId, advanced) }
            }
        }
    }

    private companion object {
        const val KEY_TIMEOUT_MS = 30_000L
    }
}
