package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.HardwareProbe
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.isSamsungBrand
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.isSupportedDevice
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.isSupportedUltraModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltraTeleDevicePolicyTest {
    @Test
    fun incompleteLensListsFallBackToUltraModels() {
        for (ratios in listOf(listOf(0.6f, 1f), listOf(0.6f, 1f, 3f), listOf(0.6f, 1f, 5f))) {
            val probe = UltraTeleDeviceSupport.probeRearCameras(arrayOf("0")) {
                Tele3xSkipPolicy.resolveTeleBand(ratios)
            }
            assertEquals(HardwareProbe.UNAVAILABLE, probe)
            assertTrue(isSupportedDevice("Samsung", null, "SM-G998B", probe))
            assertTrue(isSupportedDevice("Samsung", null, "SM-S938Q", probe))
            assertFalse(isSupportedDevice("Samsung", null, "SM-S931B", probe))
        }
    }

    @Test
    fun laterCameraCanProveBothTelephotoLenses() {
        val probe = UltraTeleDeviceSupport.probeRearCameras(arrayOf("0", "1", "20")) { id ->
            when (id) {
                "0" -> Tele3xSkipPolicy.resolveTeleBand(listOf(0.6f, 1f))
                "20" -> Tele3xSkipPolicy.resolveTeleBand(listOf(1f, 3f, 5f))
                else -> throw SecurityException()
            }
        }
        assertEquals(HardwareProbe.SUPPORTED, probe)
    }

    @Test
    fun eitherManufacturerOrBrandMustMatchSamsungExactlyIgnoringCase() {
        assertTrue(isSamsungBrand("SAMSUNG", null))
        assertTrue(isSamsungBrand("Other", "Samsung"))
        assertTrue(isSamsungBrand(null, "sAmSuNg"))
        assertFalse(isSamsungBrand(null, null))
        assertFalse(isSamsungBrand("Samsung Electronics", "Google"))
        assertFalse(isSupportedUltraModel("SM-S948Q", "Google", "Google"))
    }

    @Test
    fun regionalAndCarrierUltraModelsAreRecognizedWithoutCameraAccess() {
        val models = listOf(
            "SM-G998B", "SM-G998U1", "SM-G9980", "SM-G998N", "SC-52B",
            "SM-S908B", "SM-S908E", "SM-S908U", "SC-52C", "SCG14",
            "SM-S918B", "SM-S918U1", "SC-52D", "SCG20",
            "SM-S928B", "SM-S9280", "SC-52E", "SCG26",
            "SM-S938B", "SM-S938Q", "SC-52F", "SCG32",
            "SM-S948Q", "SM-S948B", "SM-S948U1", "SM-S948W", "SC-52G", "SCG38",
            "SM-S958B", "SM-S998", "SC-52Z", " sm-s948q ", " sc-52b ", "scg20",
        )
        for (model in models) {
            assertTrue(model, isSupportedUltraModel(model, null, "Samsung"))
            assertTrue(model, isSupportedDevice("samsung", null, model, HardwareProbe.UNAVAILABLE))
        }
    }

    @Test
    fun modelFallbackRejectsOtherGalaxyFamiliesAndPartialMatches() {
        val models = listOf(
            "SM-G988B", "SCG03", "SM-N986B", "SC-53A", "SCG06",
            "SM-G991B", "SM-G996U", "SM-S901B", "SM-S916B", "SM-S921Q", "SM-S931B",
            "SM-S941Q", "SM-S946B", "SM-S731B", "SM-S937B",
            "SM-F956B", "SM-F741B", "SM-X920", "SC-52A", "SCG44", "Pixel 10",
            "SM-S948Q/DS", "SM-G998-B", "SC-52GA", "XSCG14", "", null,
        )
        for (model in models) {
            assertFalse(model, isSupportedUltraModel(model, "Samsung", "Samsung"))
            assertFalse(model, isSupportedDevice(null, "samsung", model, HardwareProbe.UNAVAILABLE))
        }
    }

    @Test
    fun measuredHardwareTakesPrecedenceOverModelButNeverOverBrand() {
        assertTrue(isSupportedDevice("samsung", null, "SM-FUTURE", HardwareProbe.SUPPORTED))
        assertTrue(isSupportedDevice(null, "SAMSUNG", null, HardwareProbe.SUPPORTED))
        assertFalse(isSupportedDevice("Samsung", null, "SM-S948Q", HardwareProbe.UNSUPPORTED))
        assertFalse(isSupportedDevice("Samsung", null, "SM-S941Q", HardwareProbe.UNSUPPORTED))
        for (probe in HardwareProbe.entries) {
            assertFalse(isSupportedDevice("Google", "Google", "SM-S948Q", probe))
            assertFalse(isSupportedDevice("Google", "Google", "Pixel 10", probe))
        }
    }

    @Test
    fun detectedBandSupportsUnknownModelsAndEmptyCollectionUsesModelFallback() {
        val bands = listOf(requireNotNull(Tele3xSkipPolicy.resolveTeleBand(listOf(1f, 3f, 5f))))
        assertTrue(isSupportedDevice("Samsung", null, "SM-FUTURE", bands))
        assertFalse(isSupportedDevice("Google", "Google", "Pixel 10", bands))
        assertTrue(isSupportedDevice("Samsung", null, "SC-52G", emptyList()))
        assertFalse(isSupportedDevice("Samsung", null, "SM-S941Q", emptyList()))
    }
}
