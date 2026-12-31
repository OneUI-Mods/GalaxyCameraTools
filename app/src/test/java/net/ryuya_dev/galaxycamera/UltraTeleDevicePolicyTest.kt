package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.RearCamera
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.Support
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.detect
import org.junit.Assert.assertEquals
import org.junit.Test

class UltraTeleDevicePolicyTest {
    private fun probe(vararg ratios: Float?, reference: Float? = 0.5f): Support {
        val lenses = ratios.indices.associate { "lens-$it" to RearCamera(ratios[it], emptySet()) }
        return detect(arrayOf("rear")) { id ->
            if (id == "rear") RearCamera(reference, lenses.keys) else lenses[id]
        }
    }

    @Test
    fun physicalZoomIsRelativeToTheLogicalWideCamera() {
        assertEquals(Support.TELE_AND_MACRO, probe(1.5f, 0.5f, 0.3f))
        assertEquals(Support.TELE_AND_MACRO, probe(2.5f, 0.3f, 1.45f, 0.5f))
        assertEquals(Support.TELE, probe(0.5f, 1.5f))
        assertEquals(Support.TELE, probe(0.5f, 1.2f))
        assertEquals(Support.TELE, probe(0.5f, 1.9f))
    }

    @Test
    fun rejectsSingleCamerasAndOtherZoomBands() {
        assertEquals(Support.NONE, probe())
        assertEquals(Support.NONE, probe(1.5f))
        assertEquals(Support.NONE, probe(0.3f, 0.5f, 0.5f))
        assertEquals(Support.NONE, probe(0.3f, 0.5f, 1f, 2.5f))
        assertEquals(Support.NONE, probe(0.3f, 1.5f))
    }

    @Test
    fun rejectsMissingOrInvalidMeasurements() {
        for (invalid in listOf(null, 0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(Support.NONE, probe(0.3f, 0.5f, invalid))
            assertEquals(Support.NONE, probe(0.3f, 0.5f, 1.5f, reference = invalid))
        }
    }

    @Test
    fun ignoresInaccessibleAndNonRearIdsWithoutCombiningLogicalCameras() {
        val cameras = mapOf(
            "rear" to RearCamera(0.5f, setOf("rear", "wide", "ultra", "front", "hidden", "other")),
            "other" to RearCamera(1.5f, setOf("tele")),
            "wide" to RearCamera(0.5f, emptySet()),
            "ultra" to RearCamera(0.3f, emptySet()),
            "tele" to RearCamera(1.5f, emptySet()),
        )
        fun read(id: String) = if (id == "hidden") throw SecurityException() else cameras[id]
        val ids = arrayOf("hidden", "front", "other", "rear", "tele")
        assertEquals(Support.NONE, detect(ids, ::read))
        assertEquals(Support.TELE_AND_MACRO, detect(ids) { id ->
            if (id == "rear") RearCamera(0.5f, setOf("hidden", "wide", "ultra", "tele")) else read(id)
        })
    }
}
