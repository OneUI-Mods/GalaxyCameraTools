package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LensMotionTimingTest {
    @Test
    fun durationRoundsThreeQuartersAndStaysWithinBounds() {
        assertEquals(240, LensMotionTiming.duration(-1))
        assertEquals(240, LensMotionTiming.duration(144))
        assertEquals(240, LensMotionTiming.duration(320))
        assertEquals(252, LensMotionTiming.duration(336))
        assertEquals(254, LensMotionTiming.duration(338))
        assertEquals(519, LensMotionTiming.duration(692))
        assertEquals(520, LensMotionTiming.duration(3000))
    }

    @Test
    fun cubicEaseOutStartsQuicklyAndSlowsWithoutOvershoot() {
        assertEquals(0f, LensMotionTiming.phase(-1f), 0f)
        assertEquals(0f, LensMotionTiming.phase(0f), 0f)
        assertEquals(0.271f, LensMotionTiming.phase(0.1f), 0.00001f)
        assertEquals(0.875f, LensMotionTiming.phase(0.5f), 0f)
        assertEquals(0.999f, LensMotionTiming.phase(0.9f), 0.00001f)
        assertEquals(1f, LensMotionTiming.phase(1f), 0f)
        assertEquals(1f, LensMotionTiming.phase(2f), 0f)
        var previous = 0f
        var previousStep = 1f
        for (i in 1..100) {
            val current = LensMotionTiming.phase(i / 100f)
            val step = current - previous
            assertTrue(current in previous..1f)
            assertTrue(step <= previousStep)
            previous = current
            previousStep = step
        }
    }

    @Test
    fun stockCurveTimeIsLinearAndMonotonic() {
        val duration = LensMotionTiming.duration(336)
        var previous = 0
        for (elapsed in 0..duration) {
            val mapped = LensMotionTiming.curveTime(elapsed, duration, 336)
            assertEquals(Math.round(336.0 * elapsed / duration).toInt(), mapped)
            assertTrue(mapped in previous..336)
            previous = mapped
        }
    }

    @Test
    fun curveTimeHandlesInvalidDurationsAndOutOfRangeTimes() {
        assertEquals(0, LensMotionTiming.curveTime(-100, 240, 336))
        assertEquals(336, LensMotionTiming.curveTime(300, 240, 336))
        assertEquals(0, LensMotionTiming.curveTime(0, 0, 336))
        assertEquals(336, LensMotionTiming.curveTime(1, 0, 336))
        assertEquals(336, LensMotionTiming.curveTime(1, -10, 336))
        assertEquals(0, LensMotionTiming.curveTime(100, 240, -1))
    }
}
