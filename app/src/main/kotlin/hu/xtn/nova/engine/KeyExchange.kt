package hu.xtn.nova.engine

import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.PeerIdentity
import hu.xtn.nova.data.ReceivedToken
import hu.xtn.nova.data.SessionState
import hu.xtn.nova.data.StoredPreKey
import hu.xtn.nova.data.StoredSession
import hu.xtn.nova.data.toHex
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
    private val receivedTokens = database.receivedTokens()
    private val refreshing = ConcurrentHashMap<String, Mutex>()
    private val repairs = Cooldown(60_000)

    fun register() {
        client.on(PreKeyStockRequest.TYPE) { supplyPreKeys(PreKeyStockRequest.read(it)) }
        client.on(IncomingSession.TYPE) { body ->
            val incoming = IncomingSession.read(body)
            val accepted = accept(incoming)
            Log.i("Nova", "a peer started a session: ${if (accepted) "taken up" else "its key is gone"}")
            client.send(incomingSessionAck(incoming.token, accepted))
            if (!accepted) repair(contacts.resolve(incoming.memberId))
        }
    }

    /** The sessions with [memberId]'s devices, started now if there are none. */
    suspend fun sessions(memberId: String): List<PeerSession> {
        if (keys.sessions(memberId).isEmpty()) refresh(memberId)
        return known(memberId).ifEmpty { throw PeerUnreachable(memberId) }
    }

    /** The sessions stored for [memberId]. Those of this account are for its other devices, which get a copy of everything. */
    suspend fun known(memberId: String): List<PeerSession> = keys.sessions(memberId).map { PeerSession.decode(it.state) }

    /** Starts sessions with new devices of [memberId] and forgets those of removed ones. */
    suspend fun refresh(memberId: String) = refreshing.computeIfAbsent(memberId) { Mutex() }.withLock {
        val query = peerKeysQuery(memberId, keys.sessions(memberId).map { it.sessionId })
        val reply = client.request(query) { it.type == PeerKeys.TYPE && PeerKeys.read(it.body).memberId == memberId }
        val peer = PeerKeys.read(reply.body)
        if (!peer.isFound) throw PeerUnreachable(memberId)
        if (memberId == account.memberId && !peer.identityKey.contentEquals(account.keys.identity.public)) {
            Log.w("Nova", "the account has another identity key than this device")
        }

        val started = peer.offers.map { PeerSession.initiate(account.keys.identity, peer.identityKey, it) }
        var startToken = 0L
        if (started.isNotEmpty()) {
            val sequence = client.nextSequence()
            val start = startSessions(memberId, sequence, account.keys.identity.public, started.map { it.start })
            val answer = client.request(start) {
                it.type == SessionsStarted.TYPE && SessionsStarted.read(it.body).sequence == sequence
            }
            val outcome = SessionsStarted.read(answer.body)
            if (!outcome.isAccepted) throw IOException("sessions with a peer were refused")
            startToken = outcome.token
        }
        database.withTransaction {
            updateIdentity(memberId, peer.identityKey)
            keys.deleteSessions(memberId, peer.removedSessionIds)
            keys.putSessions(started.map { StoredSession(memberId, it.session.id, it.session.encode(), startToken) })
        }
        Log.i("Nova", "sessions with a peer: ${started.size} started, ${peer.removedSessionIds.size} removed")
    }

    /** Stores sessions that have moved on. Call it in the transaction that uses their result. */
    suspend fun store(memberId: String, sessions: List<PeerSession>) =
        keys.updateSessions(sessions.map { SessionState(memberId, it.id, it.encode()) })

    /**
     * Makes sure that there are sessions with all devices of [memberId], at most once a minute. If it was the message
     * [unreadable] in [sessionId] that showed the need for it, that session starts anew, unless it is newer than the
     * message: then the two devices have repaired it already.
     */
    fun repair(memberId: String, sessionId: Long = 0, unreadable: Long = 0) {
        if (!repairs.tryUse(memberId)) return
        scope.launch {
            runCatchingNetwork {
                keys.deleteSessionStartedBefore(unreadable, memberId, sessionId)
                refresh(memberId)
            }
        }
    }

    /**
     * Takes up a session, in place of the one there was with the same device: a peer starts anew when it has lost
     * its keys or cannot read what this device sends. Returns whether that was possible.
     */
    private suspend fun accept(incoming: IncomingSession): Boolean {
        val memberId = contacts.resolve(incoming.memberId)
        return database.withTransaction {
            if (receivedTokens.contains(incoming.token)) return@withTransaction true
            val preKey = takePreKey(incoming.start.preKey) ?: return@withTransaction false
            receivedTokens.add(ReceivedToken(incoming.token, System.currentTimeMillis()))
            updateIdentity(memberId, incoming.identityKey)
            val session = PeerSession.accept(account.keys.identity, preKey, incoming.identityKey, incoming.start)
            keys.putSessions(listOf(StoredSession(memberId, session.id, session.encode(), incoming.token)))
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
        keys.addPreKeys(fresh.map(StoredPreKey::of))
        client.send(preKeyStock(request.token, fresh))
    }
}
