package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomWritePacerTest {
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
