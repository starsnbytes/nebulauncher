package dev.nebulauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

class FramePacerTest {
    private class Vsync(
        hz: Int,
        private val origin: Long = 123_456_789L,
        seed: Int = 7,
    ) {
        private val period = 1_000_000_000L / hz
        private val random = Random(seed)

        fun at(k: Long) = origin + k * period + random.nextLong(-200_000L, 200_000L)

        fun count(seconds: Int) = seconds * 1_000_000_000L / period
    }

    private fun tick(fps: Int) = (1e9 / fps).toLong()

    private fun fired(
        fps: Int,
        hz: Int,
        seconds: Int,
    ): Int {
        val vsync = Vsync(hz)
        val pacer = FramePacer()
        var fires = 0
        for (k in 0 until vsync.count(seconds)) if (pacer.fires(vsync.at(k), tick(fps))) fires++
        return fires
    }

    @Test fun firesAtTheRequestedRateAt120And60Hz() {
        for (hz in listOf(120, 60)) {
            for (fps in listOf(1, 4, 12, 18, 24, 50)) {
                val expected = fps * 20
                val got = fired(fps, hz, 20)
                assertTrue("$fps fps at $hz Hz fired $got times in 20 s", abs(got - expected) <= max(1, expected / 50))
            }
        }
    }

    @Test fun aRateIncreaseFiresOnTheNextVsync() {
        val vsync = Vsync(120)
        val pacer = FramePacer()
        var k = 0L
        while (k < vsync.count(3)) pacer.fires(vsync.at(k++), tick(1))
        assertTrue(pacer.fires(vsync.at(k++), tick(50)))
        var fires = 0
        repeat(120) { if (pacer.fires(vsync.at(k++), tick(50))) fires++ }
        assertEquals(50.0, fires.toDouble(), 1.0)
    }

    @Test fun aLongPauseDoesNotLeaveTheClockBehindOrAhead() {
        val vsync = Vsync(120)
        val pacer = FramePacer()
        for (k in 0 until 120L) pacer.fires(vsync.at(k), tick(12))
        val resumed = 120L + vsync.count(5)
        assertTrue(pacer.fires(vsync.at(resumed), tick(12)))
        var fires = 0
        for (k in resumed + 1..resumed + 120) if (pacer.fires(vsync.at(k), tick(12))) fires++
        assertEquals(12.0, fires.toDouble(), 1.0)
    }

    @Test fun clocksAtTheSameRateTickOnTheSameVsyncs() {
        val vsync = Vsync(120)
        val first = FramePacer()
        val second = FramePacer()
        val firstFires = mutableListOf<Long>()
        val secondFires = mutableListOf<Long>()
        for (k in 0 until vsync.count(10)) {
            val now = vsync.at(k)
            if (first.fires(now, tick(12)) && k >= 120) firstFires += k
            if (k >= 5 && second.fires(now, tick(12)) && k >= 120) secondFires += k
        }
        assertTrue(firstFires.size >= 100)
        assertEquals(firstFires, secondFires)
    }

    @Test fun sleepingUntilShortlyBeforeTheFrameKeepsTheRateAndWakesRarely() {
        val vsync = Vsync(120)
        val pacer = FramePacer()
        val tick = tick(12)
        var wakes = 0
        var fires = 0
        var awakeFrom = Long.MIN_VALUE
        for (k in 0 until vsync.count(20)) {
            val now = vsync.at(k)
            if (now < awakeFrom) continue
            wakes++
            if (pacer.fires(now, tick)) fires++
            val idle = pacer.idleNanos(now, tick) - 12_000_000L
            awakeFrom = if (idle >= 4_000_000L) now + idle else Long.MIN_VALUE
        }
        assertEquals(240.0, fires.toDouble(), 5.0)
        assertTrue("$wakes wakes for $fires frames", wakes <= fires * 3)
    }
}
