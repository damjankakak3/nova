package hu.xtn.nova.protocol.media

import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.wire.ByteReader
import hu.xtn.nova.protocol.wire.Frame
import hu.xtn.nova.protocol.wire.frame
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private fun tokenQuery(sequence: Long): Frame = frame(834) { u32(sequence) }

private class TokenReply(val sequence: Long, val token: String, val expiresAtMs: Long) {
    companion object {
        const val TYPE = 835
        private const val LATEST_SECONDS = 100_000_000_000L

        fun read(body: ByteArray) = with(ByteReader(body)) {
            val isAccepted = u8() == 0
            val sequence = u32()
            val token = string()
            val expiry = u64() // in seconds or milliseconds
            TokenReply(sequence, if (isAccepted) token else "", if (expiry < LATEST_SECONDS) expiry * 1000 else expiry)
        }
    }
}

/** The pass for Viber's web servers, which the message server hands out. */
class MediaToken(private val client: ViberClient) {
    private val mutex = Mutex()
    private var current: TokenReply? = null

    /** Returns a valid token, but not the one that was [refused]. */
    suspend fun get(refused: String? = null): String = mutex.withLock {
        val valid = current?.takeIf { it.token != refused && it.expiresAtMs - MARGIN_MS > System.currentTimeMillis() }
        (valid ?: request().also { current = it }).token
    }

    private suspend fun request(): TokenReply {
        client.awaitOnline()
        val sequence = client.nextSequence()
        val reply = client.request(tokenQuery(sequence)) {
            it.type == TokenReply.TYPE && TokenReply.read(it.body).sequence == sequence
        }
        return TokenReply.read(reply.body).also { if (it.token.isEmpty()) throw IOException("no token for the media server") }
    }

    private companion object {
        const val MARGIN_MS = 60_000L
    }
}
