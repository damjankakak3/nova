package hu.xtn.nova.connection

import android.content.Context
import android.os.PowerManager

/** Keeps the processor running while the screen is off. Without this Android stops it in the middle of things. */
class Awake(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val moment = lock().apply { setReferenceCounted(false) }

    /** Long enough to deal with something that has just arrived. */
    fun forAMoment() = moment.acquire(MOMENT_MS)

    /** Until [work] has ended, within reason. */
    suspend fun <T> during(work: suspend () -> T): T {
        val lock = lock()
        lock.acquire(LONGEST_MS)
        try {
            return work()
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun lock() = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:work")

    private companion object {
        const val MOMENT_MS = 5_000L
        const val LONGEST_MS = 30 * 60_000L
    }
}
