package net.ryuya_dev.galaxycamera

import java.util.List
import net.ryuya_dev.galaxycamera.ZoomCurve.Point
import org.junit.Assert.*
import org.junit.Test

open class ZoomCurveTest {
    @Test
    fun reversedZoomOutMovesEachDelayToItsIntervalStart() {
        val points = listOf(Point(100f, 0), Point(50f, 16), Point(5f, 20))
        assertEquals(-1, ZoomCurve.duration(points))
        val timing = requireNotNull(ZoomCurve.normalizeForTiming(points))
        assertEquals(listOf(Point(100f, 16), Point(50f, 20), Point(5f, 0)), timing.points)
        assertEquals(36, timing.durationMillis)
        assertEquals(100f, ZoomCurve.valueAt(timing.points, 0), 0f)
        assertEquals(50f, ZoomCurve.valueAt(timing.points, 16), 0f)
        assertEquals(27.5f, ZoomCurve.valueAt(timing.points, 26), 0f)
        assertEquals(5f, ZoomCurve.valueAt(timing.points, 36), 0f)
        assertEquals(0, points.first().delayMillis)
        assertEquals(20, points.last().delayMillis)
    }

    @Test
    fun positiveFinalDelayIsIgnoredUnlessTheCurveWasReversed() {
        val pair = listOf(Point(5f, 40), Point(1f, 16))
        assertEquals(-1, ZoomCurve.duration(pair))
        assertEquals(40, ZoomCurve.normalizeForTiming(pair)?.durationMillis)
        val points = listOf(Point(1f, 16), Point(3f, 20), Point(5f, 24))
        val timing = requireNotNull(ZoomCurve.normalizeForTiming(points))
        assertEquals(36, timing.durationMillis)
        assertEquals(Point(5f, 0), timing.points.last())
        assertEquals(curve, ZoomCurve.normalizeForTiming(curve!!)?.points)
    }

    @Test
    fun zeroLengthStepsKeepEndpointsAndNativeContinuationIndices() {
        val points = listOf(Point(100f, 0), Point(50f, 16), Point(50f, 0), Point(5f, 20))
        val timing = requireNotNull(ZoomCurve.normalizeForTiming(points))
        assertEquals(listOf(Point(100f, 16), Point(50f, 20), Point(5f, 0)), timing.points)
        assertEquals(2, timing.nextNativeIndex(8))
        assertEquals(3, timing.nextNativeIndex(17))
        val forward = listOf(Point(1f, 20), Point(2f, 0), Point(2f, 16), Point(3f, 0))
        assertEquals(36, ZoomCurve.normalizeForTiming(forward)?.durationMillis)
    }

    @Test
    fun invalidTimingDataIsRejectedEvenOnSkippedPoints() {
        val start = Point(1f, 16)
        val end = Point(3f, 0)
        assertNull(ZoomCurve.normalizeForTiming(emptyList()))
        assertNull(ZoomCurve.normalizeForTiming(listOf(start)))
        assertNull(ZoomCurve.normalizeForTiming(listOf(end, end)))
        assertNull(ZoomCurve.normalizeForTiming(listOf(start, null, end)))
        for (zoom in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1f)) {
            assertNull(ZoomCurve.normalizeForTiming(listOf(start, Point(zoom, 0), end)))
        }
        for (delay in listOf(-1, 1001, Int.MAX_VALUE)) {
            assertNull(ZoomCurve.normalizeForTiming(listOf(start, Point(3f, delay))))
        }
        val longest = listOf(Point(1f, 1000), Point(1.5f, 1000), Point(2f, 1000))
        assertEquals(3000, ZoomCurve.normalizeForTiming(longest + end)?.durationMillis)
        assertNull(ZoomCurve.normalizeForTiming(longest + Point(2.5f, 1) + end))
        assertNull(ZoomCurve.normalizeForTiming(kotlin.collections.List(1001) { Point(1f, 1) }))
    }

    private val curve: MutableList<ZoomCurve.Point?>? =
        List.of<ZoomCurve.Point?>(
            ZoomCurve.Point(1f, 32),
            ZoomCurve.Point(1.2f, 16),
            ZoomCurve.Point(3f, 0),
        )

    @Test
    open fun nativeEasingAndDurationArePreserved() {
        assertEquals(48, ZoomCurve.duration(curve!!))
        assertEquals(
            (1.1f).toFloat(),
            (ZoomCurve.valueAt(curve!!, 16)).toFloat(),
            (.0001f).toFloat(),
        )
        assertEquals(
            (2.1f).toFloat(),
            (ZoomCurve.valueAt(curve!!, 40)).toFloat(),
            (.0001f).toFloat(),
        )
        assertEquals((1f).toFloat(), (ZoomCurve.valueAt(curve!!, -10)).toFloat(), (0f).toFloat())
        assertEquals((3f).toFloat(), (ZoomCurve.valueAt(curve!!, 1000)).toFloat(), (0f).toFloat())
    }

    @Test
    open fun missedFramesSampleCurrentTimeWithoutReplayingOldSteps() {
        assertEquals(
            (2.55f).toFloat(),
            (ZoomCurve.valueAt(curve!!, 44)).toFloat(),
            (.0001f).toFloat(),
        )
        assertEquals(2, ZoomCurve.nextIndex(curve!!, 44))
        assertEquals(2, ZoomCurve.nextIndex(curve!!, 999))
    }

    @Test
    open fun reverseDirectionDoesNotOvershoot() {
        val reverse = List.of<ZoomCurve.Point?>(ZoomCurve.Point(5f, 33), ZoomCurve.Point(1f, 0))
        assertEquals(33, ZoomCurve.duration(reverse))
        assertTrue(ZoomCurve.valueAt(reverse, 16) > 1 && ZoomCurve.valueAt(reverse, 16) < 5)
        assertEquals((1f).toFloat(), (ZoomCurve.valueAt(reverse, 33)).toFloat(), (0f).toFloat())
    }

    @Test
    open fun nativeSubsectionRetainsIntermediateEasingAndEndpoints() {
        val section = ZoomCurve.between(curve!!, 1.1f, 2.1f)
        assertNotNull(section)
        assertEquals(24, ZoomCurve.duration(section!!))
        assertEquals((1.1f).toFloat(), (section!!.get(0)!!.zoom).toFloat(), (.0001f).toFloat())
        assertEquals(
            (1.2f).toFloat(),
            (ZoomCurve.valueAt(section!!, 16)).toFloat(),
            (.0001f).toFloat(),
        )
        assertEquals(
            (2.1f).toFloat(),
            (ZoomCurve.valueAt(section!!, 24)).toFloat(),
            (.0001f).toFloat(),
        )
        assertNull(ZoomCurve.between(curve!!, 3f, 1f))
    }

    @Test
    open fun exactNativePairTakesPrecedenceOverAnEarlierWiderCurve() {
        val wider = List.of<ZoomCurve.Point?>(ZoomCurve.Point(.6f, 100), ZoomCurve.Point(5f, 0))
        val exact =
            List.of<ZoomCurve.Point?>(
                ZoomCurve.Point(1f, 400),
                ZoomCurve.Point(3f, 16),
                ZoomCurve.Point(3f, 0),
            )
        val selected =
            ZoomCurve.transition(List.of<MutableList<ZoomCurve.Point?>?>(wider, exact), 1f, 3f)
        assertEquals(exact, selected)
        assertEquals(416, ZoomCurve.duration(selected!!))
        assertNotNull(ZoomCurve.transition(List.of<MutableList<ZoomCurve.Point?>?>(wider), 1f, 3f))
    }

    @Test
    open fun invalidCurveIsRejectedBeforeTakingOverTheNativeRunner() {
        assertEquals(
            -1,
            ZoomCurve.duration(
                List.of<ZoomCurve.Point?>(ZoomCurve.Point(1f, -1), ZoomCurve.Point(3f, 0))
            ),
        )
        assertEquals(
            -1,
            ZoomCurve.duration(
                List.of<ZoomCurve.Point?>(ZoomCurve.Point(Float.NaN, 16), ZoomCurve.Point(3f, 0))
            ),
        )
    }
}
