package hu.xtn.nova.protocol.wire

/** Tokens count milliseconds from here, in all but their lowest 22 bits. */
private const val TOKEN_EPOCH_MS = 0x4400000000
private const val LONGEST_DELAY_MS = 90L * 24 * 60 * 60_000

/**
 * When the server accepted what has this [token]. The time that comes with a message is often the one of its
 * delivery, [statedMs], which is much later if this device was offline.
 */
internal fun acceptedAt(token: Long, statedMs: Long): Long {
    val tokenMs = (token ushr 22) + TOKEN_EPOCH_MS
    return if (tokenMs in statedMs - LONGEST_DELAY_MS..statedMs) tokenMs else statedMs
}
