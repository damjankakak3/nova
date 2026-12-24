package hu.xtn.nova.connection

import android.content.Context
import android.os.PowerManager

/** Keeps the processor running while the screen is off. Without this Android stops it in the middle of things. */
class Awake(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val moment = lock().apply { setReferenceCounted(false) }

    /** Long enough to deal with something that has just arrived. */
    fun forAMoment() = moment.acquire(MOMENT_MS)

    /** Until [work] has ended, but no longer than [atMostMs]. */
    suspend fun <T> during(atMostMs: Long = 30 * 60_000L, work: suspend () -> T): T {
        val lock = lock()
        lock.acquire(atMostMs)
        try {
            return work()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun lock() = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:work")

    private companion object {
        const val MOMENT_MS = 5_000L
    }
}
