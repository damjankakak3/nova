package hu.xtn.nova.engine

import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.PeerIdentity
import hu.xtn.nova.data.StoredPreKey
import hu.xtn.nova.data.StoredSession
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.crypto.KeyPair
import hu.xtn.nova.protocol.e2e.IncomingSession
import hu.xtn.nova.protocol.e2e.PeerKeys
import hu.xtn.nova.protocol.e2e.PeerSession
import hu.xtn.nova.protocol.e2e.PreKey
import hu.xtn.nova.protocol.e2e.PreKeyStockRequest
import hu.xtn.nova.protocol.e2e.SessionsStarted
import hu.xtn.nova.protocol.e2e.incomingSessionAck
import hu.xtn.nova.protocol.e2e.peerKeysQuery
import hu.xtn.nova.protocol.e2e.preKeyStock
import hu.xtn.nova.protocol.e2e.startSessions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The person has no Viber account, or none of their devices can receive encrypted messages. */
class PeerUnreachable(val memberId: String) : Exception("no devices to encrypt for")

/** Maintains an encrypted session with every device of the people this account talks to. */
class KeyExchange(
    private val account: Account,
    private val client: ViberClient,
    private val database: NovaDatabase,
    private val contacts: ContactService,
    private val scope: CoroutineScope,
) {
    private val keys = database.keys()
    private val refreshing = ConcurrentHashMap<String, Mutex>()
    private val repairs = Cooldown(60_000)

    fun register() {
        client.on(PreKeyStockRequest.TYPE) { supplyPreKeys(PreKeyStockRequest.read(it)) }
        client.on(IncomingSession.TYPE) { body ->
            val incoming = IncomingSession.read(body)
            val accepted = accept(incoming)
            client.send(incomingSessionAck(incoming.token, accepted))
            if (!accepted) repair(contacts.resolve(incoming.memberId))
        }
    }

    /** The sessions with [memberId]'s devices, started now if there are none. */
    suspend fun sessions(memberId: String): List<PeerSession> {
        if (keys.sessions(memberId).isEmpty()) refresh(memberId)
        return keys.sessions(memberId).map { PeerSession.decode(it.state) }
            .ifEmpty { throw PeerUnreachable(memberId) }
    }

    /** Sessions with this account's other devices, which get a copy of everything sent from here. */
    suspend fun ownSessions(): List<PeerSession> = keys.sessions(account.memberId).map { PeerSession.decode(it.state) }

    /** Starts sessions with new devices of [memberId] and forgets those of removed ones. */
    suspend fun refresh(memberId: String) = refreshing.computeIfAbsent(memberId) { Mutex() }.withLock {
        val query = peerKeysQuery(memberId, keys.sessions(memberId).map { it.sessionId })
        val reply = client.request(query) { it.type == PeerKeys.TYPE && PeerKeys.read(it.body).memberId == memberId }
        val peer = PeerKeys.read(reply.body)
        if (!peer.isFound) throw PeerUnreachable(memberId)

        val started = peer.offers.map { PeerSession.initiate(account.keys.identity, peer.identityKey, it) }
        if (started.isNotEmpty()) {
            val sequence = client.nextSequence()
            val start = startSessions(memberId, sequence, account.keys.identity.public, started.map { it.start })
            val answer = client.request(start) {
                it.type == SessionsStarted.TYPE && SessionsStarted.read(it.body).sequence == sequence
            }
            if (!SessionsStarted.read(answer.body).isAccepted) throw IOException("sessions with a peer were refused")
        }
        database.withTransaction {
            updateIdentity(memberId, peer.identityKey)
            keys.deleteSessions(memberId, peer.removedSessionIds)
            store(memberId, started.map { it.session })
        }
    }

    /** Stores sessions that have moved on. Call it in the transaction that uses their result. */
    suspend fun store(memberId: String, sessions: List<PeerSession>) =
        keys.putSessions(sessions.map { StoredSession(memberId, it.id, it.encode()) })

    /** Renews the sessions with a peer whose messages cannot be read, at most once a minute. */
    fun repair(memberId: String) {
        if (repairs.tryUse(memberId)) scope.launch { runCatchingNetwork { refresh(memberId) } }
    }

    private suspend fun accept(incoming: IncomingSession): Boolean {
        val memberId = contacts.resolve(incoming.memberId)
        return database.withTransaction {
            if (keys.session(memberId, incoming.start.sessionId) != null) return@withTransaction true // delivered twice
            val preKey = takePreKey(incoming.start.preKey) ?: return@withTransaction false
            updateIdentity(memberId, incoming.identityKey)
            store(memberId, listOf(PeerSession.accept(account.keys.identity, preKey, incoming.identityKey, incoming.start)))
            true
        }
    }

    private suspend fun takePreKey(publicKey: ByteArray): PreKey? {
        val fallback = account.keys.fallback
        if (publicKey.contentEquals(fallback.key.public)) return fallback
        val stored = keys.preKey(publicKey.toHex()) ?: return null
        keys.deletePreKey(stored.publicKey)
        return PreKey(KeyPair(stored.privateKey), KeyPair(stored.ratchetPrivateKey))
    }

    private suspend fun updateIdentity(memberId: String, identityKey: ByteArray) {
        val known = keys.identity(memberId)
        if (known?.identityKey.contentEquals(identityKey)) return
        keys.putIdentity(PeerIdentity(memberId, identityKey))
        if (known != null) contacts.onIdentityChanged(memberId)
    }

    private suspend fun supplyPreKeys(request: PreKeyStockRequest) {
        val fresh = List(request.count) { PreKey.generate() }
        keys.addPreKeys(fresh.map { StoredPreKey(it.key.public.toHex(), it.key.private, it.ratchet.private) })
        client.send(preKeyStock(request.token, fresh))
    }
}

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): String = toHexString()
