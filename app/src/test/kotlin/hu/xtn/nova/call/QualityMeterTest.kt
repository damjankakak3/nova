package hu.xtn.nova.call

import hu.xtn.nova.call.CallQuality.Level
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class QualityMeterTest {
    private val meter = QualityMeter()

    @Test
    fun `the delay decides while nothing is lost`() {
        val levels = listOf(22, 150, 250, 500).map { meter.measure(it, receivedInAll = 100, lostInAll = 0).level }
        assertEquals(listOf(Level.EXCELLENT, Level.GOOD, Level.FAIR, Level.POOR), levels)
    }

    @Test
    fun `lost packets count while they are recent`() {
        assertEquals(Level.EXCELLENT, meter.measure(22, receivedInAll = 100, lostInAll = 0).level)
        assertEquals(Level.POOR, meter.measure(22, receivedInAll = 170, lostInAll = 30).level)
        val later = (1..12).map { meter.measure(22, receivedInAll = 170L + it * 100, lostInAll = 30).level }
        assertEquals(Level.EXCELLENT, later.last())
    }
}
