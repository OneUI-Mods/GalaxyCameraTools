package net.ryuya_dev.galaxycamera

import org.junit.Assert.*
import org.junit.Test

class CameraMetadataTypesTest {
    @Test
    fun runningPhysicalIdDecodesBytesUpToTheFirstNull() {
        assertEquals("56", formatRunningPhysicalId(byteArrayOf(53, 54, 0)))
        assertEquals("56", formatRunningPhysicalId(byteArrayOf(53, 54, 0, 55, 0)))
        assertEquals("56", formatRunningPhysicalId(byteArrayOf(53, 54)))
        assertEquals("[5, 6]", formatRunningPhysicalId(intArrayOf(5, 6)))
        assertEquals("56", formatRunningPhysicalId("56"))
        assertNull(formatRunningPhysicalId(null))
    }

    @Test
    fun integerKeyRetainsBoxedJavaType() {
        assertEquals("java.lang.Integer", CameraMetadataTypes.integer.name)
        assertFalse(CameraMetadataTypes.integer.isPrimitive)
        assertTrue(CameraMetadataTypes.integer.isInstance(120))
    }

    @Test
    fun zoomKeyRetainsBoxedJavaType() {
        assertEquals("java.lang.Float", CameraMetadataTypes.float.name)
        assertFalse(CameraMetadataTypes.float.isPrimitive)
        assertTrue(CameraMetadataTypes.float.isInstance(0.6f))
    }

    @Test
    fun dualCameraDisableKeyRetainsBoxedJavaType() {
        assertEquals("java.lang.Boolean", CameraMetadataTypes.boolean.name)
        assertFalse(CameraMetadataTypes.boolean.isPrimitive)
        assertTrue(CameraMetadataTypes.boolean.isInstance(true))
    }
}
