package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
import android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
import net.ryuya_dev.galaxycamera.ActiveLensClassifier.classify
import net.ryuya_dev.galaxycamera.ActiveLensClassifier.estimateWideRatio
import net.ryuya_dev.galaxycamera.ActiveLensClassifier.resolvePhysicalId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class ActiveLensClassifierTest {
    private fun rear(ratio: Float) = classify(LENS_FACING_BACK, ratio / 2, 0.5f, 6.5f)

    private fun placement(rotation: Float, width: Int, rtl: Boolean = false, edges: IntArray = intArrayOf()) =
        computeLensIndicatorPlacement(300, 45, width, 18, 16, rotation, rtl, edges, edges.size, 8)

    @Test
    fun compactLabelsKeepOnlyTheLensIdentifier() {
        assertEquals("F", LensBadge.Front.compactLabel())
        assertEquals("0.6x", LensBadge.UltraWide.compactLabel())
        assertEquals("1x", LensBadge.Wide.compactLabel())
        assertEquals("3x", LensBadge.Tele(3).compactLabel())
        assertEquals("5x", LensBadge.SuperTele(5).compactLabel())
        assertEquals("10x", LensBadge.SuperTele(10).compactLabel())
        assertEquals("6.5mm", LensBadge.FocalLength(6.54f).compactLabel())
    }

    @Test
    fun compactTextKeepsItsScaleWhenItFitsOrThereIsNoUsableSpace() {
        assertEquals(1f, computeCompactTextScaleX(37, 20f, 2), 0f)
        assertEquals(1f, computeCompactTextScaleX(37, 35f, 2), 0f)
        assertEquals(1f, computeCompactTextScaleX(2, 40f, 2), 0f)
        assertEquals(1f, computeCompactTextScaleX(0, 40f, 2), 0f)
    }

    @Test
    fun compactTextReservesSpaceForRoundingInLandscape() {
        val padding = 8
        val available = 45 - padding
        for (width in listOf(35.5f, 37f, 62.5f)) {
            val scale = computeCompactTextScaleX(available, width, marginPx = 2)
            assertEquals(35f / width, scale, 0.00001f)
            val pillWidth = ceil(width * scale).toInt() + padding
            for (extraPx in 1..2) {
                assertNotNull(placement(90f, pillWidth + extraPx))
            }
        }
    }

    @Test
    fun visibleIconRotationTakesPriorityEvenWhenUpright() {
        assertEquals(90f, resolveIndicatorRotation(90f, -90f, 180f), 0f)
        assertEquals(0f, resolveIndicatorRotation(0f, 90f, 90f), 0f)
    }

    @Test
    fun emptyIconListUsesEntryButtonRotationEvenWhenUpright() {
        assertEquals(-90f, resolveIndicatorRotation(null, -90f, -90f), 0f)
        assertEquals(0f, resolveIndicatorRotation(null, 0f, 90f), 0f)
    }

    @Test
    fun missingIconsAndButtonInvertAncestorRotationAndNormalizeZero() {
        assertEquals(-90f, resolveIndicatorRotation(null, null, 90f), 0f)
        assertEquals(90f, resolveIndicatorRotation(null, null, -90f), 0f)
        for (rotation in listOf(0f, -0f)) {
            assertEquals(0f.toRawBits(), resolveIndicatorRotation(null, null, rotation).toRawBits())
        }
    }

    @Test
    fun quarterTurnNormalizesNegativeAndRepeatedTurnsWithStrictBoundaries() {
        for (angle in listOf(46f, 90f, 134f, 226f, 270f, 314f, -90f, -270f, 450f, -450f)) {
            assertTrue(angle.toString(), isQuarterTurnRotation(angle))
        }
        for (angle in listOf(0f, 45f, 135f, 180f, 225f, 315f, 360f, -45f, -135f)) {
            assertFalse(angle.toString(), isQuarterTurnRotation(angle))
        }
    }

    @Test
    fun portraitUsesFullWidthAndKeepsTheStartMarginInRtl() {
        for (rotation in listOf(0f, 180f)) {
            assertEquals(LensIndicatorPlacement(16f, 13.5f), placement(rotation, 72))
            assertEquals(LensIndicatorPlacement(212f, 13.5f), placement(rotation, 72, true))
            assertNull(placement(rotation, 285))
            assertNull(placement(rotation, 72, edges = intArrayOf(95, 130)))
        }
    }

    @Test
    fun landscapeUsesVisualBoundsForHeightGapAndCenterPivotOnBothSides() {
        for (rotation in listOf(90f, -90f, 270f)) {
            assertEquals(LensIndicatorPlacement(7.5f, 13.5f), placement(rotation, 35, false, intArrayOf(42, 66)))
            assertEquals(LensIndicatorPlacement(257.5f, 13.5f), placement(rotation, 35, true, intArrayOf(234, 258)))
            assertNull(placement(rotation, 35, false, intArrayOf(41, 65)))
            assertNull(placement(rotation, 35, true, intArrayOf(235, 259)))
            assertEquals(LensIndicatorPlacement(2.5f, 13.5f), placement(rotation, 45))
            assertNull(placement(rotation, 46))
            assertNull(placement(rotation, 0))
        }
    }

    @Test
    fun indicatorRequiresEightUnitsOfSpaceOnEitherSideEvenWhileMoving() {
        assertTrue(hasLensIndicatorSpace(16f, 72, 96f, 180, 8, rtl = false))
        assertFalse(hasLensIndicatorSpace(16f, 72, 95.9f, 180, 8, rtl = false))
        assertFalse(hasLensIndicatorSpace(16f, 72, 80f, 180, 8, rtl = false))
        assertTrue(hasLensIndicatorSpace(212f, 72, 24f, 180, 8, rtl = true))
        assertFalse(hasLensIndicatorSpace(212f, 72, 24.1f, 180, 8, rtl = true))
        assertFalse(hasLensIndicatorSpace(212f, 72, 40f, 180, 8, rtl = true))
    }

    @Test
    fun rightAlignedIconsLeaveSpaceInAFullWidthListInBothDirections() {
        val listWidth = 1440
        val rightAligned = intArrayOf(1280, 1328, 1200, 1248)
        val rtlLeft = listWidth - 16 - 72
        assertTrue(hasLensIndicatorSpace(16, 72, rightAligned, rightAligned.size, 8, rtl = false))
        assertTrue(hasLensIndicatorSpace(rtlLeft, 72, rightAligned, rightAligned.size, 8, rtl = true))
    }

    @Test
    fun noVisibleIconsLeaveSpaceEvenAfterTheListWasFull() {
        val previousEdges = intArrayOf(0, 1440)
        assertTrue(hasLensIndicatorSpace(16, 72, previousEdges, edgeCount = 0, gap = 8, rtl = false))
        assertTrue(hasLensIndicatorSpace(1352, 72, previousEdges, edgeCount = 0, gap = 8, rtl = true))
    }

    @Test
    fun nearestIconDeterminesTheGapRegardlessOfChildOrder() {
        val edges = intArrayOf(1200, 1248, 96, 144, 1296, 1344, 320, 368)
        assertTrue(hasLensIndicatorSpace(16, 72, edges, edges.size, 8, rtl = false))
        assertTrue(hasLensIndicatorSpace(1352, 72, edges, edges.size, 8, rtl = true))
        edges[2] = 95
        edges[5] = 1345
        assertFalse(hasLensIndicatorSpace(16, 72, edges, edges.size, 8, rtl = false))
        assertFalse(hasLensIndicatorSpace(1352, 72, edges, edges.size, 8, rtl = true))
    }

    @Test
    fun frontAndWideLensesUseTheCorrectFacingAndBoundaries() {
        assertEquals(LensBadge.Front, classify(LENS_FACING_FRONT, null, null, null))
        assertEquals(LensBadge.UltraWide, rear(0.58f))
        assertEquals(LensBadge.UltraWide, rear(Math.nextDown(0.85f)))
        for (ratio in listOf(0.85f, 1f, 1.7f)) assertEquals(LensBadge.Wide, rear(ratio))
    }

    @Test
    fun nominalTelephotoZoomAccountsForSensorSizeAndRounding() {
        assertEquals(LensBadge.Tele(2), rear(1.71f))
        for (ratio in listOf(2.4f, 2.891f, 3f, 3.8f)) assertEquals(LensBadge.Tele(3), rear(ratio))
        assertEquals(LensBadge.Tele(4), rear(4.29f))
        for (ratio in listOf(4.3f, 4.906f, 5f, 6.5f)) assertEquals(LensBadge.SuperTele(5), rear(ratio))
        assertEquals(LensBadge.SuperTele(7), rear(6.8f))
        for (ratio in listOf(8f, 9.7f, 10f, 12f)) assertEquals(LensBadge.SuperTele(10), rear(ratio))
        assertEquals(LensBadge.SuperTele(13), rear(12.8f))
    }

    @Test
    fun standaloneRearLensesShareAReferenceOrShowMillimeters() {
        val wide = estimateWideRatio(listOf(1.5f, 2.5f, 0.3f, 0.5f))
        assertEquals(0.5f, requireNotNull(wide), 0f)
        assertEquals(LensBadge.Tele(3), classify(LENS_FACING_BACK, 1.5f, wide, 7f))
        assertEquals(LensBadge.SuperTele(10), classify(LENS_FACING_BACK, 5f, wide, 11f))
        assertEquals(0.5f, requireNotNull(estimateWideRatio(listOf(0.5f, 1.5f, 2.5f))), 0f)
        assertNull(estimateWideRatio(listOf(1f, Float.NaN, 0f)))
        for (reference in listOf(null, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(LensBadge.FocalLength(6.5f), classify(LENS_FACING_BACK, 1f, reference, 6.5f))
        }
        assertEquals(LensBadge.FocalLength(6.5f), rear(Float.NaN))
        assertNull(classify(LENS_FACING_BACK, null, null, -1f))
    }

    @Test
    fun physicalIdPrefersRunningThenStandardThenCurrent() {
        assertEquals("52", resolvePhysicalId(byteArrayOf(53, 50, 0, 55), "20") { error("不要な参照") })
        assertEquals("52", resolvePhysicalId("52", "20") { "56" })
        assertEquals("52", resolvePhysicalId(52, "20") { "56" })
        assertEquals("52", resolvePhysicalId(intArrayOf(52), "20") { "56" })
        for (missing in listOf(null, -1, "", "  ", byteArrayOf(0), intArrayOf(52, 56))) {
            assertEquals("56", resolvePhysicalId(missing, "20") { "56" })
        }
        assertEquals("0", resolvePhysicalId(null, "0") { null })
        assertEquals("52", resolvePhysicalId(null, "52") { " " })
        assertNull(resolvePhysicalId(null, null) { null })
    }
}
