package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomWritePacerTest {
    @Test
    fun sixtyHzWritesEveryFrameUntilThermalPacingFollowsThirtyFpsPreview() {
        val normal = ZoomWritePacer()
        val limited = ZoomWritePacer()
        val duration = LensMotionTiming.durationForZoom(0.6f, 5f) * 1_000_000L
        for (frame in 0L..25L) {
            val now = frame * 1_000_000_000L / 60
            val previewFrame = frame / 2
            val zoom = LensMotionTiming.zoomAt(0.6f, 5f, now.toFloat() / duration)
            val value = Math.round(zoom * 1000f)
            assertTrue(normal.accept(value, now, false, false, previewFrame))
            assertEquals(frame % 2 == 0L, limited.accept(value, now, false, true, previewFrame))
        }
        assertTrue(normal.accept(5000, duration, true, false, 12))
        assertTrue(limited.accept(5000, duration, true, true, 12))
    }

    @Test
    fun twoDisplayFramesAreEnoughEvenWithJitter() {
        val pacer = ZoomWritePacer()
        assertTrue(pacer.accept(1000, 0L, false, false, 1))
        assertFalse(pacer.accept(1100, 8_333_333L, false, false, 2))
        assertTrue(pacer.accept(1200, 15_900_000L, false, false, 3))
        assertFalse(pacer.accept(1300, 29_899_999L, false, false, 4))
        assertTrue(pacer.accept(1400, 29_900_000L, false, false, 5))
    }

    @Test
    fun finalFrameIsSubmittedEvenWhenUnchangedOrThermallyLimited() {
        val pacer = ZoomWritePacer()
        assertTrue(pacer.accept(1000, 0L, false, true, 1))
        assertFalse(pacer.accept(1000, 17_000_000L, false, true, 2))
        assertTrue(pacer.accept(1200, 18_000_000L, false, true, 2))
        assertFalse(pacer.accept(1300, 35_000_000L, false, true, 2))
        assertTrue(pacer.accept(1400, 36_000_000L, false, true, 3))
        assertTrue(pacer.accept(1400, 37_000_000L, true, true, 3))
    }
}
