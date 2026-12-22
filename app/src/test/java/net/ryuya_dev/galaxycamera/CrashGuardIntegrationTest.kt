package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardIntegrationTest {
    @Test
    fun nonPositiveCountStartsWindowAtCurrentTime() {
        for (count in listOf(-1, 0)) {
            assertEquals(CrashWindow.State(2_000L, 1), CrashWindow.record(2_000L, 1_000L, count))
        }
    }

    @Test
    fun windowKeepsItsBoundariesEvenAfterBlocking() {
        val started = 1_000L
        for (count in 1..4) {
            val last = requireNotNull(CrashWindow.record(started + 119_999L, started, count))
            assertEquals(CrashWindow.State(started, count + 1), last)
            assertEquals(count >= 2, last.blocked())
            for (now in listOf(started - 1L, started + 120_000L)) {
                assertEquals(CrashWindow.State(now, 1), CrashWindow.record(now, started, count))
            }
        }
    }

    @Test
    fun startupGuardSeparatesCaptureProcesses() {
        assertNotEquals(
            CrashGuard.startupGuardFileName(ConfigProvider.SMART_CAPTURE),
            CrashGuard.startupGuardFileName(CameraHostPolicy.RECORDER_PROCESS),
        )
    }

    @Test
    fun resetEpochIsStableAndPositiveOnlyForNonEmptyTokens() {
        assertEquals(0L, CrashGuard.resetEpochFromToken(""))
        val epoch = CrashGuard.resetEpochFromToken("manual-reset-1")
        assertTrue(epoch > 0L)
        assertEquals(epoch, CrashGuard.resetEpochFromToken("manual-reset-1"))
        assertNotEquals(epoch, CrashGuard.resetEpochFromToken("manual-reset-2"))
    }
}
