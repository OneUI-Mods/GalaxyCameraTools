package net.ryuya_dev.galaxycamera

import java.io.ByteArrayInputStream
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import org.junit.Assert.*
import org.junit.Test

class CompanionModuleInstallerTest {
    @Test
    fun installerStagesPrivateFileAndNeverRequestsReboot() {
        val script = CompanionModuleInstaller.installCommand(File("/data/user/0/test's path/module.zip"))
        assertTrue(script.contains("TMP_ZIP=/data/local/tmp/gcam_companion_install.zip"))
        assertTrue(script.contains("cat '/data/user/0/test'\\''s path/module.zip'"))
        for (part in listOf("umask 077", "set -C", "trap 'rm -f", "ksud module install", "apd module install",
            "magisk --install-module", "timeout -k 5 90")) {
            assertTrue(part, script.contains(part))
        }
        assertFalse(script.contains("reboot"))
    }

    @Test
    fun outputIsBoundedButFullyDrained() {
        val stream = ByteArrayInputStream(ByteArray(128 * 1024) { 65 })
        val output = CompanionModuleInstaller.Output(stream)
        assertEquals(64 * 1024, output.collect().length)
        assertFalse(output.timedOut)
        assertEquals(0, stream.available())
    }

    @Test
    fun inheritedOpenPipeDoesNotBlockCompletion() {
        val stream = PipedInputStream()
        PipedOutputStream(stream).use {
            val output = CompanionModuleInstaller.Output(stream)
            output.collect(20)
            assertTrue(output.timedOut)
        }
    }

    @Test
    fun distinguishesRootDenialFromInstallerErrorsAndWarnings() {
        val marker = "GCAM_ROOT_GRANTED\n"
        val denied = InstallResult(CompanionModuleInstaller.rootResult(1, "", "denied", false))
        assertTrue(denied.rootDenied)
        val failed = CompanionModuleInstaller.rootResult(1, marker, "failed", false)
        assertEquals(RootResult(false, "failed"), failed)
        val warning = InstallResult(CompanionModuleInstaller.rootResult(
            0, marker + "installed", "Warning: No mount metamodule installed", false,
        ))
        assertEquals("installed\nWarning: No mount metamodule installed", warning.output)
        assertTrue(warning.success)
        assertTrue(warning.noMetamoduleWarning)
        assertFalse(warning.rootDenied)
    }

    @Test
    fun missingRootMarkerNeverSucceedsEvenWithZeroExitCode() {
        assertEquals(RootResult(false, "", true), CompanionModuleInstaller.rootResult(0, "", "", false))
        assertEquals(RootResult(false, ""), CompanionModuleInstaller.rootResult(0, "", "", true))
        assertFalse(CompanionModuleInstaller.rootResult(0, "missing GCAM_ROOT_GRANTED", "", false).success)
    }
}
