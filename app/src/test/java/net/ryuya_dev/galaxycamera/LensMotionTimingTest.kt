package net.ryuya_dev.galaxycamera

import kotlin.math.abs
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LensMotionTimingTest {
    private val invalidZooms =
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)

    @Test
    fun durationScalesWithLogZoomSpanInBothDirections() {
        for ((from, to, expected) in listOf(
            Triple(1f, 1.01f, 260),
            Triple(0.6f, 1f, 277),
            Triple(1f, 2f, 294),
            Triple(2f, 4f, 294),
            Triple(1f, 3f, 331),
            Triple(1f, 5f, 378),
            Triple(0.6f, 5f, 425),
            Triple(1f, 20f, 430),
            Triple(Float.MIN_VALUE, Float.MAX_VALUE, 430),
        )) {
            assertEquals(expected, LensMotionTiming.durationForZoom(from, to))
            assertEquals(expected, LensMotionTiming.durationForZoom(to, from))
        }
    }

    @Test
    fun durationFallsBackForInvalidOrIdenticalZooms() {
        assertEquals(280, LensMotionTiming.durationForZoom(3f, 3f))
        for (invalid in invalidZooms) {
            assertEquals(280, LensMotionTiming.durationForZoom(invalid, 1f))
            assertEquals(280, LensMotionTiming.durationForZoom(1f, invalid))
        }
    }

    @Test
    fun nativeDurationRoundsAndStaysWithinBounds() {
        assertEquals(240, LensMotionTiming.duration(-1))
        assertEquals(240, LensMotionTiming.duration(370))
        assertEquals(241, LensMotionTiming.duration(371))
        assertEquals(260, LensMotionTiming.duration(400))
        assertEquals(326, LensMotionTiming.duration(501))
        assertEquals(419, LensMotionTiming.duration(645))
        assertEquals(420, LensMotionTiming.duration(646))
        assertEquals(420, LensMotionTiming.duration(Int.MAX_VALUE))
    }

    @Test
    fun phaseIsStrictlyIncreasingWithoutOvershoot() {
        assertEquals(0f, LensMotionTiming.phase(-1f), 0f)
        assertEquals(0f, LensMotionTiming.phase(0f), 0f)
        assertEquals(0f, LensMotionTiming.phase(Float.NaN), 0f)
        assertEquals(1f, LensMotionTiming.phase(1f), 0f)
        assertEquals(1f, LensMotionTiming.phase(2f), 0f)
        var previous = 0f
        for (i in 1..10000) {
            val current = LensMotionTiming.phase(i / 10000f)
            assertTrue(current > previous && current <= 1f)
            previous = current
        }
    }

    @Test
    fun phaseLimitsInitialTravelAndDeceleratesThroughoutTheSecondHalf() {
        assertTrue(LensMotionTiming.phase(0.1f) in 0.17f..0.24f)
        assertTrue(LensMotionTiming.phase(0.25f) in 0.44f..0.52f)
        assertTrue(LensMotionTiming.phase(0.5f) in 0.76f..0.83f)
        assertTrue(LensMotionTiming.phase(0.75f) in 0.93f..0.96f)
        var previous = LensMotionTiming.phase(0.5f)
        var previousStep = 1f
        for (i in 51..100) {
            val current = LensMotionTiming.phase(i / 100f)
            val step = current - previous
            assertTrue(step > 0f && step < previousStep)
            previous = current
            previousStep = step
        }
    }

    @Test
    fun logZoomIsMonotoneAndOpticallySymmetric() {
        val from = 0.6f
        val to = 5f
        assertEquals(from, LensMotionTiming.zoomAt(from, to, -1f), 0f)
        assertEquals(from, LensMotionTiming.zoomAt(from, to, 0f), 0f)
        assertEquals(to, LensMotionTiming.zoomAt(from, to, 1f), 0f)
        assertEquals(to, LensMotionTiming.zoomAt(from, to, 2f), 0f)
        assertEquals(3f, LensMotionTiming.zoomAt(3f, 3f, 0.4f), 0f)
        var previousIn = from
        var previousOut = to
        for (i in 1..1000) {
            val t = i / 1000f
            val zoomIn = LensMotionTiming.zoomAt(from, to, t)
            val zoomOut = LensMotionTiming.zoomAt(to, from, t)
            assertTrue(zoomIn > previousIn && zoomIn <= to)
            assertTrue(zoomOut < previousOut && zoomOut >= from)
            assertEquals(zoomIn / from, to / zoomOut, 0.000002f)
            previousIn = zoomIn
            previousOut = zoomOut
        }
    }

    @Test
    fun zoomUsesBezierPhaseInLogSpace() {
        // 経過率と倍率の比率を線形に結び付けたり、緩急を二重に掛けたりしない。
        assertEquals(1.2598007f, LensMotionTiming.zoomAt(1f, 3f, 0.1f), 0.0001f)
        assertEquals(2.3581534f, LensMotionTiming.zoomAt(1f, 3f, 0.5f), 0.0001f)
        assertEquals(1.0088199f, LensMotionTiming.zoomAt(3f, 1f, 0.9f), 0.0001f)
    }

    @Test
    fun liveLensPairsDecelerateWithoutPausingOrJumpingAtThirtyAndSixtyFps() {
        val lenses = listOf(0.6f, 1f, 2f, 3f, 5f)
        for (from in lenses) for (to in lenses) for (fps in listOf(30, 60)) {
            if (from == to) continue
            val duration = LensMotionTiming.durationForZoom(from, to)
            var previous = from
            var previousStep = Double.POSITIVE_INFINITY
            var frame = 0
            do {
                val progress = (++frame * 1000f / (fps * duration)).coerceAtMost(1f)
                val zoom = LensMotionTiming.zoomAt(from, to, progress)
                val step = abs(ln(zoom.toDouble() / previous))
                assertTrue("$from → $to, $fps fps, $frame", step > 0 && step < previousStep)
                previousStep = step
                previous = zoom
            } while (progress < 1f)
            assertEquals(to, previous, 0f)
        }
    }

    @Test
    fun retargetReversesAtTheLastUnroundedZoom() {
        val current = LensMotionTiming.zoomAt(0.6f, 5f, 0.33f)
        assertEquals(2.1f, current, 0.05f)
        val start = LensMotionTiming.startZoom(5f, 1f, current)
        assertEquals(current, LensMotionTiming.zoomAt(start, 1f, 0f), 0f)
        assertTrue(LensMotionTiming.zoomAt(start, 1f, 0.1f) in 1f..<current)
        assertEquals(1f, LensMotionTiming.zoomAt(start, 1f, 1f), 0f)
    }

    @Test
    fun retargetKeepsNativeStartWhenCurrentZoomIsMissingInvalidOrTooClose() {
        for (current in invalidZooms + listOf(null, 1f, 0.9995f, 1.0005f)) {
            assertEquals(3f, LensMotionTiming.startZoom(3f, 1f, current), 0f)
        }
        assertEquals(1.002f, LensMotionTiming.startZoom(3f, 1f, 1.002f), 0f)
    }

    @Test
    fun invalidZoomUsesTheValidEndpointOrUnity() {
        for (invalid in invalidZooms) {
            assertEquals(3f, LensMotionTiming.zoomAt(invalid, 3f, 0.5f), 0f)
            assertEquals(2f, LensMotionTiming.zoomAt(2f, invalid, 0.5f), 0f)
            assertEquals(1f, LensMotionTiming.zoomAt(invalid, invalid, 0.5f), 0f)
        }
        assertEquals(2f, LensMotionTiming.zoomAt(2f, 3f, Float.NaN), 0f)
        assertTrue(LensMotionTiming.zoomAt(Float.MIN_VALUE, Float.MAX_VALUE, 0.5f).isFinite())
    }

    @Test
    fun blurPeaksInTheMiddleAndIncreasesWithZoomRatioUpToTheCap() {
        val peak = LensMotionTiming.zoomInBlurAlpha(1f, 2f, 0.5f)
        assertEquals(0.2924924f, peak, 0.000001f)
        assertEquals(0.48f, LensMotionTiming.zoomInBlurAlpha(1f, 5f, 0.5f), 0f)
        var previous = 0f
        for (i in 1..50) {
            val t = i / 100f
            val alpha = LensMotionTiming.zoomInBlurAlpha(1f, 2f, t)
            assertTrue(alpha > previous && alpha <= peak)
            assertEquals(alpha, LensMotionTiming.zoomInBlurAlpha(1f, 2f, 1f - t), 0.000001f)
            previous = alpha
        }
    }

    @Test
    fun blurIsOffAtEndpointsOnZoomOutAndForInvalidInputs() {
        for (t in invalidZooms + listOf(1f, 2f)) {
            assertEquals(0f, LensMotionTiming.zoomInBlurAlpha(1f, 3f, t), 0f)
        }
        for (invalid in invalidZooms) {
            assertEquals(0f, LensMotionTiming.zoomInBlurAlpha(invalid, 3f, 0.5f), 0f)
            assertEquals(0f, LensMotionTiming.zoomInBlurAlpha(1f, invalid, 0.5f), 0f)
        }
        assertEquals(0f, LensMotionTiming.zoomInBlurAlpha(1f, 1f, 0.5f), 0f)
        assertEquals(0f, LensMotionTiming.zoomInBlurAlpha(3f, 1f, 0.5f), 0f)
    }

    @Test
    fun overlapRequiresReadyPreviewAndDirectionSpecificTravelThreshold() {
        for (zoomOut in listOf(true, false)) {
            val threshold = if (zoomOut) 0.45f else 0.52f
            assertFalse(LensMotionTiming.shouldStartOverlapFade(threshold - 0.001f, true, zoomOut))
            assertFalse(LensMotionTiming.shouldStartOverlapFade(threshold, false, zoomOut))
            assertTrue(LensMotionTiming.shouldStartOverlapFade(threshold, true, zoomOut))
            assertFalse(LensMotionTiming.shouldStartOverlapFade(1f, false, zoomOut))
            assertTrue(LensMotionTiming.shouldStartOverlapFade(1f, true, zoomOut))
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
