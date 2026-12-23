package hu.xtn.nova.engine

import android.os.SystemClock
import android.util.Log
import java.io.IOException

/** Allows something once per [intervalMs] for each key, so that a lasting problem does not flood the server. */
class Cooldown(private val intervalMs: Long) {
    private val usedAt = HashMap<Any, Long>()

    @Synchronized
    fun tryUse(key: Any): Boolean {
        val now = SystemClock.elapsedRealtime()
        usedAt.values.removeAll { now - it >= intervalMs }
        return usedAt.putIfAbsent(key, now) == null
    }
}

/** Runs work in the background that is simply tried again later when the connection drops. */
suspend fun runCatchingNetwork(block: suspend () -> Unit) {
    try {
        block()
    } catch (failure: IOException) {
        Log.i("Nova", "background request failed", failure)
    } catch (failure: PeerUnreachable) {
        Log.i("Nova", "background request failed", failure)
    }
}
