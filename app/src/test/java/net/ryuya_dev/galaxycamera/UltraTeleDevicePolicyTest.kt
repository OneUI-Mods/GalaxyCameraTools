package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.isSamsungBrand
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.isSupportedDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltraTeleDevicePolicyTest {
    @Test
    fun manufacturerOrBrandMustMatchEvenWithBothIdentifiers() {
        assertTrue(isSamsungBrand("SAMSUNG", null))
        assertTrue(isSamsungBrand("Other", "Samsung"))
        assertFalse(isSamsungBrand(null, null))
        assertFalse(isSamsungBrand("Samsung Electronics", "Google"))
        assertFalse(isSupportedDevice("Google", "Google", "SM-S948Q", "m3q", "m3q"))
        assertFalse(isSupportedDevice(null, null, "SM-S948U", null))
    }

    @Test
    fun regionalAndUnlockedModelsMatchWithoutCameraAccess() {
        for (suffix in listOf("", "B", "U", "U1", "W", "N", "0", "Q", "D", "J")) {
            assertTrue(suffix, isSupportedDevice(null, "Samsung", "SM-S948$suffix", null))
        }
        assertTrue(isSupportedDevice("samsung", null, " sm-s948q ", "unknown"))
    }

    @Test
    fun carrierModelsUseEitherDeviceCode() {
        for (model in listOf("SC-52G", "SCG38", null)) {
            assertTrue(isSupportedDevice("samsung", null, model, " M3q "))
            assertTrue(isSupportedDevice(null, "SAMSUNG", model, "other", " m3Q "))
            assertFalse(isSupportedDevice("samsung", null, model, "m3qxx"))
        }
    }

    @Test
    fun rejectsOlderDualTelephotoAndUnrelatedModels() {
        for (model in listOf(
            "SM-G998B", "SM-S908E", "SM-S918U1", "SM-S9280", "SM-S938Q",
            "SC-52B", "SC-52C", "SC-52D", "SC-52E", "SC-52F", "SCG14", "SCG20", "SCG26", "SCG32",
            "SM-S941Q", "SM-S946B", "SM-S958B", "SM-S948Q/DS", "SM-S948-B", "XSM-S948Q", "", null,
        )) {
            assertFalse(model, isSupportedDevice("Samsung", "Samsung", model, "pa3q", "b0q"))
        }
    }
}
