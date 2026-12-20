package net.ryuya_dev.galaxycamera

import org.junit.Assert.*
import org.junit.Test

open class LensPreviewGeometryTest {
    @Test
    fun targetToleranceUsesBothAbsoluteAndRelativeError() {
        assertTrue(LensPreviewGeometry.matchesTargetZoom(0.529f, 0.5f))
        assertFalse(LensPreviewGeometry.matchesTargetZoom(0.531f, 0.5f))
        assertTrue(LensPreviewGeometry.matchesTargetZoom(4.83f, 5f))
        assertFalse(LensPreviewGeometry.matchesTargetZoom(4.82f, 5f))
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertFalse(LensPreviewGeometry.matchesTargetZoom(invalid, 1f))
            assertFalse(LensPreviewGeometry.matchesTargetZoom(1f, invalid))
        }
    }

    @Test
    fun arrivalRequiresTwoConsecutiveMatches() {
        val tracker = ZoomArrivalTracker(1f, 3f)
        assertFalse(tracker.observe(3f))
        assertFalse(tracker.observe(2.8f))
        assertFalse(tracker.observe(3f))
        assertFalse(tracker.observe(Float.NaN))
        assertFalse(tracker.observe(3f))
        assertTrue(tracker.observe(3f))
    }

    @Test
    fun consecutiveRoundedValuesCanReachTheTarget() {
        val tracker = ZoomArrivalTracker(5f, 1f)
        assertFalse(tracker.observe(1.033f))
        assertTrue(tracker.observe(0.99f))
    }

    @Test
    fun clampedZoomRequiresFourConsecutiveStableDeltas() {
        val tracker = ZoomArrivalTracker(1f, 0.5f)
        assertFalse(tracker.observe(0.62f))
        assertFalse(tracker.observe(0.621f))
        assertFalse(tracker.observe(0.6f))
        assertFalse(tracker.observe(0.601f))
        assertFalse(tracker.observe(0.598f))
        assertFalse(tracker.observe(0.602f))
        assertTrue(tracker.observe(0.6f))
    }

    @Test
    fun stationaryAndOppositeMotionDoNotCountAsConvergence() {
        for (direction in listOf(-1f, 1f)) {
            val tracker = ZoomArrivalTracker(1f, 1f + direction * 0.5f)
            repeat(6) { assertFalse(tracker.observe(1f)) }
            repeat(6) { assertFalse(tracker.observe(1f + direction * 0.009f)) }
            repeat(6) { assertFalse(tracker.observe(1f - direction * 0.2f)) }
            repeat(4) { assertFalse(tracker.observe(1f + direction * 0.4f)) }
            assertTrue(tracker.observe(1f + direction * 0.4f))
        }
    }

    @Test
    open fun outgoingPictureAndIncomingViewHaveTheSameFieldOfViewDuringZoomOut() {
        val from: Float = 5f
        val target: Float = 1f
        for (current in floatArrayOf(5f, 4f, 3f, 2f, 1f)) {
            assertEquals(
                (from * LensPreviewGeometry.snapshotScale(from, current)).toFloat(),
                (target * LensPreviewGeometry.incomingScale(target, current)).toFloat(),
                (0.00001f).toFloat(),
            )
        }
    }

    @Test
    open fun incomingPreviewNeverShrinksToRevealUnpaintedEdges() {
        for (target in floatArrayOf(0.6f, 1f, 3f, 5f)) for (current in
            floatArrayOf(0.6f, 1f, 2f, 3f, 5f)) assertTrue(
            LensPreviewGeometry.incomingScale(target, current) >= 1f
        )
    }

    @Test
    open fun completedTransitionReturnsIncomingPreviewToItsOriginalScale() {
        for (target in floatArrayOf(0.6f, 1f, 3f, 5f)) assertEquals(
            (1f).toFloat(),
            (LensPreviewGeometry.incomingScale(target, target)).toFloat(),
            (0f).toFloat(),
        )
    }
}
