package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantUiContractTest {
    @Test
    fun onlyDualTelephotoDevicesShowThe3xSwitch() {
        val supported = AssistantUi17.visibleSwitches(true).map { it.key }
        val unsupported = AssistantUi17.visibleSwitches(false).map { it.key }
        assertTrue(ConfigProvider.SKIP_TELE_3X in supported)
        assertFalse(ConfigProvider.SKIP_TELE_3X in unsupported)
        assertEquals(supported - ConfigProvider.SKIP_TELE_3X, unsupported)
    }

    @Test
    fun switchesUseOnlyDistinctWritableProviderKeys() {
        val keys = AssistantUi17.ASSISTANT_SWITCHES.map { it.key }
        val providerKeys = requireNotNull(ConfigProvider.KEYS).toSet()
        assertTrue(providerKeys.containsAll(keys))
        assertEquals(keys.size, keys.toSet().size)
        assertFalse(ConfigProvider.SHUTTER_MENU in keys)
        assertEquals(
            listOf(
                ConfigProvider.FPS,
                ConfigProvider.VIDEO,
                ConfigProvider.ANIMATION,
                ConfigProvider.LIGHT,
                ConfigProvider.FOCUS,
                ConfigProvider.PANEL_LIGHT,
                ConfigProvider.CAMERA2,
                ConfigProvider.LENS_MOTION,
                ConfigProvider.SKIP_TELE_3X,
                ConfigProvider.LIGHT_PREVIEW,
            ),
            keys,
        )
    }
}
