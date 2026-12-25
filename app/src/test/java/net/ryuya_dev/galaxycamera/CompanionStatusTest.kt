package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.CompanionStatus.shouldAutoUpdate
import net.ryuya_dev.galaxycamera.CompanionStatus.state
import org.junit.Assert.*
import org.junit.Test

class CompanionStatusTest {
    private val active = mapOf(
        "debug.galaxycameratools.tele3x_hal" to "1",
        "debug.galaxycameratools.tele3x_hal_state" to "active",
        "debug.galaxycameratools.tele3x_hal_ver" to "2",
        "debug.galaxycameratools.tele3x_hal_proc" to "vendor.samsung.hardware.camera.provider-service_64",
    )

    @Test
    fun formatVersionKeepsExactlyOneLowercasePrefix() {
        for (name in listOf("v0.2.43", "0.2.43", "vv0.2.43", "V0.2.43", "  vV0.2.43\t", " 0.2.43 ")) {
            assertEquals(name, "v0.2.43", CompanionStatus.formatVersion(name))
        }
    }

    @Test
    fun activeRequiresFlagAndStateAndCurrentOrNewerVersion() {
        assertEquals(active.keys, CompanionStatus.keys.toSet())
        for (bundled in 1..2) {
            assertEquals(CompanionState.ACTIVE, state(active, bundled, false))
            assertFalse(shouldAutoUpdate(active, bundled, false))
        }
        for (props in listOf(
            emptyMap(), active - CompanionStatus.HAL, active - CompanionStatus.STATE,
            active + (CompanionStatus.HAL to "0"), active + (CompanionStatus.STATE to "disabled"),
            active + (CompanionStatus.STATE to "unsupported_device"),
        )) {
            assertEquals(CompanionState.NOT_INSTALLED, state(props, 2, false))
            assertFalse(shouldAutoUpdate(props, 2, false))
        }
    }

    @Test
    fun restartedProviderIsActiveBeforeFirstCameraSession() {
        for (process in listOf("restarted_ready", "bind_restarted_ready")) {
            val props = active + (CompanionStatus.PROCESS to process)
            assertEquals(CompanionState.ACTIVE, state(props, 2, false))
            assertFalse(shouldAutoUpdate(props, 2, false))
        }
    }

    @Test
    fun failedRestartOnVersionOneStillTriggersUpdateToVersionTwo() {
        val props = mapOf(
            CompanionStatus.VERSION to "1",
            CompanionStatus.HAL to "0",
            CompanionStatus.STATE to "mount_failed",
            CompanionStatus.PROCESS to "restart_unverified",
        )
        assertEquals(CompanionState.UPDATE_AVAILABLE, state(props, 2, false))
        assertTrue(shouldAutoUpdate(props, 2, false))
        assertFalse(shouldAutoUpdate(props, 2, true))
    }

    @Test
    fun versionsThreeThroughFiveUpdateOnceToVersionSix() {
        for (version in listOf("3", "4", "5")) {
            val previous = active + (CompanionStatus.VERSION to version)
            assertEquals(CompanionState.UPDATE_AVAILABLE, state(previous, 6, false))
            assertTrue(shouldAutoUpdate(previous, 6, false))
            assertFalse(shouldAutoUpdate(previous, 6, true))
            assertEquals(CompanionState.PENDING_REBOOT, state(previous, 6, true))
        }
        val current = active + (CompanionStatus.VERSION to "6")
        assertEquals(CompanionState.ACTIVE, state(current, 6, false))
        assertFalse(shouldAutoUpdate(current, 6, false))
    }

    @Test
    fun versionMustBePositiveAndNumericForUpdates() {
        for (version in listOf("", "0", "-1", "1.0.0", "2147483648")) {
            val props = active + (CompanionStatus.VERSION to version)
            assertFalse(shouldAutoUpdate(props, 3, false))
            assertEquals(CompanionState.NOT_INSTALLED, state(props, 3, false))
        }
        assertFalse(shouldAutoUpdate(emptyMap(), 3, false))
        assertTrue(shouldAutoUpdate(mapOf(CompanionStatus.VERSION to "1"), 2, false))
    }

    @Test
    fun reportedStatesRemainVisibleUntilAnUpdateIsAvailable() {
        for ((name, expected) in mapOf(
            "no_metamodule" to CompanionState.NO_METAMODULE,
            "mount_failed" to CompanionState.MOUNT_FAILED,
            "patch_failed" to CompanionState.PATCH_FAILED,
            "registration_failed" to CompanionState.REGISTRATION_FAILED,
            "boot_timeout" to CompanionState.BOOT_TIMEOUT,
            "pending_mount" to CompanionState.PENDING_MOUNT,
            "stock_active" to CompanionState.STOCK_ACTIVE,
        )) {
            val props = active + (CompanionStatus.HAL to "0") + (CompanionStatus.STATE to name)
            assertEquals(expected, state(props, 2, false))
            assertEquals(expected, state(props - CompanionStatus.VERSION, 2, false))
            assertEquals(CompanionState.UPDATE_AVAILABLE, state(props, 3, false))
            assertTrue(shouldAutoUpdate(props, 3, false))
            assertEquals(CompanionState.PENDING_REBOOT, state(props, 3, true))
        }
    }

    @Test
    fun bootTimeoutIsAlsoReportedAsAMountFailureDetail() {
        val props = mapOf(
            CompanionStatus.VERSION to "2",
            CompanionStatus.HAL to "0",
            CompanionStatus.STATE to "mount_failed",
            CompanionStatus.PROCESS to "boot_timeout",
        )
        assertEquals(CompanionState.BOOT_TIMEOUT, state(props, 2, false))
        assertEquals(CompanionState.MOUNT_FAILED, state(props - CompanionStatus.PROCESS, 2, false))
        assertEquals(CompanionState.UPDATE_AVAILABLE, state(props, 3, false))
        assertEquals(CompanionState.PENDING_REBOOT, state(props, 3, true))
    }

    @Test
    fun pendingMountIsNotActiveEvenWithTheHalFlagSet() {
        val props = active + (CompanionStatus.STATE to "pending_mount") + (CompanionStatus.PROCESS to "pending")
        assertEquals(CompanionState.PENDING_MOUNT, state(props, 2, false))
    }

    @Test
    fun pendingInstallSupersedesAbsentOrOldPropertiesUntilReboot() {
        val stage = CompanionStage(3, 42, noMetamoduleWarning = true)
        assertTrue(stage.isPendingReboot(42, 3))
        assertTrue(stage.isPendingReboot(42, 2))
        assertFalse(stage.isPendingReboot(42, 4))
        assertFalse(stage.isPendingReboot(43, 3))
        assertEquals(CompanionState.PENDING_REBOOT, state(emptyMap(), 3, true))
        assertEquals(CompanionState.UPDATE_AVAILABLE, state(active, 3, false))
        assertTrue(shouldAutoUpdate(active, 3, false))
        assertFalse(shouldAutoUpdate(active, 3, true))
        assertEquals(CompanionState.PENDING_REBOOT, state(active, 3, true))
        val updated = active + (CompanionStatus.VERSION to "3")
        assertEquals(CompanionState.PENDING_REBOOT, state(updated, 3, true))
        assertEquals(CompanionState.ACTIVE, state(updated, 3, false))
    }
}
