package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.MacroModePolicy.ModeTransition
import net.ryuya_dev.galaxycamera.MacroModePolicy.missingMacroZoomButtons
import net.ryuya_dev.galaxycamera.MacroModePolicy.resolveModeTransition
import org.junit.Assert.*
import org.junit.Test

class MacroModePolicyTest {
    @Test
    fun slotUsesOnlyBackCameraAndDoesNotShareMutableMaps() {
        assertEquals(29, MacroModePolicy.MACRO_SLOT_MODE_ID)
        assertEquals(0, MacroModePolicy.PHOTO_MODE_ID)
        assertEquals("SHOOTING_MODE_SUPER_SLOW_MOTION", MacroModePolicy.MACRO_SLOT_COMMAND_NAME)
        assertEquals("SHOOTING_MODE_PHOTO", MacroModePolicy.PHOTO_COMMAND_NAME)
        val features = MacroModePolicy.buildMacroFeatureMap()
        assertFalse(features.containsKey("front"))
        assertEquals(
            mapOf(
                "back" to "SUPER_SLOW_MOTION", "enable" to "true", "more" to "false",
                "order" to "4", "info" to "-1", "big-info" to "false",
            ),
            features,
        )
        features.clear()
        assertEquals(6, MacroModePolicy.buildMacroFeatureMap().size)
    }

    @Test
    fun onlyMacroStartsAtUltraWideRegardlessOfPreviousZoom() {
        assertEquals(600, MacroModePolicy.MACRO_INITIAL_ZOOM_LEVEL)
        for (level in listOf(600, 1000, 3000, 15000)) {
            assertEquals(600, MacroModePolicy.resolveInitialZoomLevel(level, macroActive = true))
            assertEquals(level, MacroModePolicy.resolveInitialZoomLevel(level, macroActive = false))
        }
    }

    @Test
    fun capsOnlyMacroAndNeverRaisesStockLimit() {
        assertEquals(15000, MacroModePolicy.MACRO_MAX_ZOOM_LEVEL)
        for (level in listOf(0, 600, 10000, 14999, 15000, 15001, 100000, Int.MAX_VALUE)) {
            assertEquals(level, MacroModePolicy.clampZoomLevel(level, false))
            assertEquals(minOf(level, 15000), MacroModePolicy.clampZoomLevel(level, true))
        }
    }

    @Test
    fun lensRowKeepsStockButtonsThroughTenTimesButExcludesHundredTimes() {
        val allowed = listOf("WIDE", "NORMAL", "NORMAL_X2", "TELE", "SECOND_TELE", "SECOND_TELE_X2")
        val commands = (allowed + listOf("X100", "UNKNOWN"))
            .map { "BACK_CAMERA_ZOOM_$it" } + "FRONT_CAMERA_ANGLE_FULL"
        assertEquals(commands.take(allowed.size), commands.filter(MacroModePolicy::shouldKeepZoomButton))
    }

    @Test
    fun missingShortcutsUseAscendingLevelsAndReuseHundredTimesCommandAtFifteenTimes() {
        val five = 5000 to "BACK_CAMERA_ZOOM_SECOND_TELE"
        val ten = 10000 to "BACK_CAMERA_ZOOM_SECOND_TELE_X2"
        val fifteen = 15000 to "BACK_CAMERA_ZOOM_X100"
        val stock = listOf(600, 1000, 2000, 3000)
        assertEquals(listOf(five, ten, fifteen), missingMacroZoomButtons(emptyList()))
        assertEquals(listOf(five, ten, fifteen), missingMacroZoomButtons(stock))
        assertEquals(listOf(ten, fifteen), missingMacroZoomButtons(stock + 5000))
        assertEquals(listOf(five, fifteen), missingMacroZoomButtons(stock + 10000))
        assertEquals(listOf(fifteen), missingMacroZoomButtons(stock + listOf(10000, 5000, 5000)))
        assertEquals(listOf(five, ten), missingMacroZoomButtons(stock + 15000))
        assertTrue(missingMacroZoomButtons(stock + listOf(15000, 5000, 10000)).isEmpty())
    }

    private enum class Button {
        BACK_CAMERA_ZOOM_WIDE,
        BACK_CAMERA_ZOOM_TELE,
        BACK_CAMERA_ZOOM_SECOND_TELE,
        BACK_CAMERA_ZOOM_SECOND_TELE_X2,
        BACK_CAMERA_ZOOM_X100,
    }

    @Test
    fun nullableButtonsRetainHostArrayTypeAndInputOrder() {
        val buttons = arrayOf(
            null, Button.BACK_CAMERA_ZOOM_TELE, Button.BACK_CAMERA_ZOOM_X100,
            Button.BACK_CAMERA_ZOOM_SECOND_TELE_X2, null, Button.BACK_CAMERA_ZOOM_SECOND_TELE,
            Button.BACK_CAMERA_ZOOM_WIDE,
        )
        val filtered = MacroModePolicy.filterZoomButtons(buttons)
        assertEquals(buttons.javaClass, filtered.javaClass)
        assertEquals(
            listOf(
                Button.BACK_CAMERA_ZOOM_TELE, Button.BACK_CAMERA_ZOOM_SECOND_TELE_X2,
                Button.BACK_CAMERA_ZOOM_SECOND_TELE, Button.BACK_CAMERA_ZOOM_WIDE,
            ),
            filtered.toList(),
        )
        assertNull(buttons.first())
        assertEquals(Button.BACK_CAMERA_ZOOM_X100, buttons[2])
        assertEquals(0, MacroModePolicy.filterZoomButtons(arrayOfNulls<Button>(3)).size)
    }

    @Test
    fun frontCameraAndOtherModesClearMacroBeforeSessionAndAfterNotification() {
        assertTrue(MacroModePolicy.isRearPhoto(0, 0))
        assertTrue(MacroModePolicy.isRearPhoto(0, 1, isFacingSwitch = true))
        assertFalse(MacroModePolicy.isRearPhoto(0, 0, isFacingSwitch = true))
        assertFalse(MacroModePolicy.isRearPhoto(0, 1))
        assertFalse(MacroModePolicy.isRearPhoto(1, 0))
        assertFalse(MacroModePolicy.isRearPhoto(1, 1, isFacingSwitch = true))
    }

    @Test
    fun switchingBetweenPhotoAndMacroRebuildsTheSameEngine() {
        assertEquals(ModeTransition(true, 0, true, false), resolveModeTransition(false, 29, 0, false))
        assertEquals(ModeTransition(false, 0, true, false), resolveModeTransition(true, 0, 0, false))
        assertEquals(ModeTransition(true, 0, false, true), resolveModeTransition(true, 29, 0, false))
        assertEquals(ModeTransition(false, 0, false, false), resolveModeTransition(false, 0, 0, false))
    }

    @Test
    fun otherModesAndFacingSwitchUseStockSessionChange() {
        assertEquals(ModeTransition(false, 1, false, false), resolveModeTransition(true, 1, 0, false))
        assertEquals(ModeTransition(true, 0, false, false), resolveModeTransition(false, 29, 1, false))
        assertEquals(ModeTransition(true, 0, false, false), resolveModeTransition(false, 29, 0, true))
        assertEquals(ModeTransition(false, 0, false, false), resolveModeTransition(true, 0, 0, true))
        assertEquals(ModeTransition(true, 0, false, false), resolveModeTransition(true, 29, 0, true))
        assertEquals(ModeTransition(true, 0, false, false), resolveModeTransition(false, 29, Int.MIN_VALUE, false))
    }
}
