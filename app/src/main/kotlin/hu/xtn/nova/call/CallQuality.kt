package hu.xtn.nova.call

import org.webrtc.RTCStatsReport
import kotlin.math.roundToInt

/** How well a call gets through. [roundTripMs] is the time to the other side, or to the bridge of a group call, and back. */
data class CallQuality(val roundTripMs: Int, val level: Level) {
    enum class Level { EXCELLENT, GOOD, FAIR, POOR }
}

/** Judges a connection by its delay and by the share of packets that went missing lately. */
class QualityMeter {
    private var received = 0L
    private var lost = 0L
    private var loss = 0.0

    /** Returns null while WebRTC has not measured the delay. */
    fun measure(report: RTCStatsReport): CallQuality? {
        val stats = report.statsMap
        val route = stats.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId")
        val roundTrip = stats[route]?.members?.get("currentRoundTripTime") as? Double ?: return null
        val streams = stats.values.filter { it.type == "inbound-rtp" }
        fun total(name: String) = streams.sumOf { (it.members[name] as? Number)?.toLong() ?: 0 }
        return measure((roundTrip * 1000).roundToInt(), total("packetsReceived"), total("packetsLost"))
    }

    /** [receivedInAll] and [lostInAll] count from the start of the call. */
    fun measure(roundTripMs: Int, receivedInAll: Long, lostInAll: Long): CallQuality {
        val newlyLost = (lostInAll - lost).coerceAtLeast(0)
        val expected = (receivedInAll - received).coerceAtLeast(0) + newlyLost
        received = receivedInAll
        lost = lostInAll
        // A single lost packet should not make the verdict jump.
        if (expected > 0) loss += (newlyLost.toDouble() / expected - loss) * WEIGHT_OF_LATEST
        val level = when {
            roundTripMs >= 400 || loss >= 0.08 -> CallQuality.Level.POOR
            roundTripMs >= 220 || loss >= 0.03 -> CallQuality.Level.FAIR
            roundTripMs >= 120 || loss >= 0.01 -> CallQuality.Level.GOOD
            else -> CallQuality.Level.EXCELLENT
        }
        return CallQuality(roundTripMs, level)
    }

    private companion object {
        const val WEIGHT_OF_LATEST = 0.4
    }
}
