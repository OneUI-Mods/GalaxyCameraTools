package net.ryuya_dev.galaxycamera

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfigurationAccessReceiverTest {
    private val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    @Test
    fun hostsCanReadDexKitAndUpdateSettingsEvenWithoutCameraPermission() {
        val hosts = listOf(ConfigProvider.ASSISTANT, ConfigProvider.CAMERA, ConfigProvider.EXPERT, ConfigProvider.SYSTEM_UI)
        for (name in hosts) {
            for (cameraClient in listOf(false, true)) {
                val grants = requireNotNull(providerGrants(name, cameraClient))
                assertEquals(name, read or write, grants.configFlags)
                assertEquals(name, read, grants.dexKitFlags)
            }
        }
    }

    @Test
    fun smartCaptureReportsStatusWithoutDexKitAccess() {
        assertEquals(
            ProviderGrants(read or write, 0),
            providerGrants(ConfigProvider.SMART_CAPTURE, cameraClient = false),
        )
    }

    @Test
    fun cameraPermissionAloneOnlyGrantsSettingsReadAccess() {
        val name = "example.camera"
        val grants = requireNotNull(providerGrants(name, cameraClient = true))
        assertEquals(read, grants.configFlags)
        assertEquals(0, grants.dexKitFlags)
        assertNull(providerGrants(name, cameraClient = false))
    }
}
