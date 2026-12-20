package net.ryuya_dev.galaxycamera

import org.junit.Assert.*
import org.junit.Test

open class PreviewPolicyTest {
    @Test
    fun mildCameraHeatDoesNotLimitPreviewOrZoom() {
        assertEquals(16, PreviewPolicy.CAMERA_HEAT_LIMIT)
        for (heat in 0..15) assertFalse("heat=$heat", PreviewPolicy.isCameraHeatLimited(heat))
        for (heat in 16..32) assertTrue("heat=$heat", PreviewPolicy.isCameraHeatLimited(heat))
    }

    @Test
    open fun supportedNormalPhotoCanUse60() {
        assertTrue(PreviewPolicy.eligible(true, 0, 1, true, 16666667, 0))
    }

    @Test
    open fun unsupportedAndUnknownStreamsKeepNative() {
        assertFalse(PreviewPolicy.eligible(true, 0, 1, true, 0, 0))
        assertFalse(PreviewPolicy.eligible(true, 0, 1, true, 33333333, 0))
        assertFalse(PreviewPolicy.eligible(true, 0, 1, false, 16666667, 0))
    }

    @Test
    open fun videoNightProAndHeatDoNotUsePhotoOverride() {
        assertFalse(PreviewPolicy.eligible(true, 1, 2, true, 16666667, 0))
        assertFalse(PreviewPolicy.eligible(true, 18, 1, true, 16666667, 0))
        assertFalse(PreviewPolicy.eligible(true, 3, 1, true, 16666667, 0))
        assertFalse(PreviewPolicy.eligible(true, 0, 1, true, 16666667, 3))
        assertFalse(PreviewPolicy.eligible(false, 0, 1, true, 16666667, 0))
    }
}
