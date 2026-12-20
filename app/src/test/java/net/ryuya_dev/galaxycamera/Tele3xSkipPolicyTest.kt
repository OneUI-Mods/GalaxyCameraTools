package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.resolveTeleBand
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.shouldDisableDualCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Tele3xSkipPolicyTest {
    @Test
    fun s26UltraStopsSwitchingJustBefore3xAndReleasesAt5x() {
        val band = requireNotNull(resolveTeleBand(listOf(0.6f, 1f, 3f, 5f)))
        assertEquals(2.65f, band.minZoom, 0.0001f)
        assertEquals(5f, band.nextLensZoom, 0f)
        for (step in 60..10000) {
            val zoom = step / 100f
            assertEquals("zoom=$zoom", step in 265..499, shouldDisableDualCamera(true, zoom, band))
        }
        assertTrue(shouldDisableDualCamera(true, Math.nextDown(5f), band))
    }

    @Test
    fun measuredS26UltraKeepsCroppingUntilNominal5x() {
        val band = requireNotNull(resolveTeleBand(listOf(0.580f, 1.000f, 2.891f, 4.906f)))
        assertEquals(2.541f, band.minZoom, 0.0001f)
        assertEquals(5f, band.nextLensZoom, 0f)
        assertFalse(shouldDisableDualCamera(true, Math.nextDown(band.minZoom), band))
        assertTrue(shouldDisableDualCamera(true, band.minZoom, band))
        assertTrue(shouldDisableDualCamera(true, 4.95f, band))
        assertFalse(shouldDisableDualCamera(true, 5f, band))
    }

    @Test
    fun earlierUltraModelsKeepCroppingUntilNominal10x() {
        val band = requireNotNull(resolveTeleBand(listOf(0.6f, 1f, 2.95f, 9.7f)))
        assertEquals(2.6f, band.minZoom, 0.0001f)
        assertEquals(10f, band.nextLensZoom, 0f)
        assertTrue(shouldDisableDualCamera(true, 5f, band))
        assertTrue(shouldDisableDualCamera(true, 9.9f, band))
        assertFalse(shouldDisableDualCamera(true, 10f, band))
    }

    @Test
    fun only3xTelephotoNeverDisablesLensSwitching() {
        val band = resolveTeleBand(listOf(0.6f, 1f, 3f))
        assertNull(band)
        for (zoom in listOf(3f, 4.9f, 5f, 10f, 100f, Float.MAX_VALUE)) {
            assertFalse(shouldDisableDualCamera(true, zoom, band))
        }
    }

    @Test
    fun no3xTelephotoLeavesSwitchingAlone() {
        for (ratios in listOf(emptyList(), listOf(1f), listOf(0.6f, 1f, 5f), listOf(2.39f, 3.81f))) {
            val band = resolveTeleBand(ratios)
            assertNull(band)
            for (zoom in listOf(0.6f, 1f, 3f, 4.9f, 5f, 100f)) {
                assertFalse(shouldDisableDualCamera(true, zoom, band))
            }
        }
    }

    @Test
    fun disabledAndInvalidZoomNeverDisableSwitching() {
        val band = requireNotNull(resolveTeleBand(listOf(1f, 3f, 5f)))
        for (zoom in listOf(2.65f, 3f, 4.9f, 5f, 100f)) {
            assertFalse(shouldDisableDualCamera(false, zoom, band))
        }
        for (zoom in listOf(Float.NaN, Float.NEGATIVE_INFINITY, -1f, 0f, Float.POSITIVE_INFINITY)) {
            assertFalse(shouldDisableDualCamera(true, zoom, band))
        }
    }

    @Test
    fun picksLowestMatchingLensesAndClampsEarlyCutoff() {
        val band = requireNotNull(resolveTeleBand(listOf(10f, 3.8f, 4.2f, 2.4f, 4.3f, 1f)))
        assertEquals(2.2f, band.minZoom, 0f)
        assertEquals(5f, band.nextLensZoom, 0f)
        assertEquals(3.45f, requireNotNull(resolveTeleBand(listOf(1f, 3.8f, 5f))).minZoom, 0.0001f)
    }

    @Test
    fun normalizationPreservesLongerLensesAndUnclassifiedRatios() {
        for (ratio in listOf(5.2f, 6.2f, 7f, 8.49f, 10.3f)) {
            val band = requireNotNull(resolveTeleBand(listOf(1f, 3f, ratio)))
            assertEquals(ratio, band.nextLensZoom, 0f)
        }
        assertEquals(10f, requireNotNull(resolveTeleBand(listOf(3f, 8.5f))).nextLensZoom, 0f)
        assertNull(resolveTeleBand(listOf(3f, 4.29f, Float.NaN, Float.POSITIVE_INFINITY)))
    }
}
