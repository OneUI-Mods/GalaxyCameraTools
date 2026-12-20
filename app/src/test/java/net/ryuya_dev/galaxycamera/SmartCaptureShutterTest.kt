package net.ryuya_dev.galaxycamera

import org.junit.Assert.*
import org.junit.Test

class SmartCaptureShutterTest {
    @Test
    fun disabledNeverIntervenesOrQueriesCamera() {
        for (sound in SmartCaptureSound.entries) {
            assertFalse(sound.shouldSuppress(false, true, { error("不要な照会") }, { error("不要な照会") }))
        }
    }

    @Test
    fun recordingUsesEitherCameraSignalAndReadsPropertyOnlyAsNeeded() {
        val sound = SmartCaptureSound.RECORDING
        assertTrue(sound.shouldSuppress(true, false, { true }, { error("不要な照会") }))
        assertTrue(sound.shouldSuppress(true, false, { false }, { "1" }))
        for (value in listOf("", "0", "true", "10")) {
            assertFalse(sound.shouldSuppress(true, true, { false }, { value }))
        }
    }

    @Test
    fun forceChecksAreOverriddenButNormalScreenshotSoundIsPreserved() {
        for (forced in listOf(false, true)) {
            assertTrue(SmartCaptureSound.FORCE_CHECK.shouldSuppress(true, forced, { false }, { "" }))
            assertEquals(forced, SmartCaptureSound.SCREENSHOT.shouldSuppress(true, forced, { true }, { "1" }))
        }
    }
}
