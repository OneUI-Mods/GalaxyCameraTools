package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.compat.DexKitConfig
import org.junit.Assert.*
import org.junit.Test

/** メーカー縛り撤廃と SystemUI ステータス表示対象を検証するテスト。 */
class CameraHostPolicyTest {
    @Test
    fun sdkAndContractDetermineSupportWithoutManufacturerLock() {
        assertTrue(CameraHostPolicy.allowsPackageOnSdk(35, ConfigProvider.CAMERA))
        assertFalse(CameraHostPolicy.allowsPackageOnSdk(35, ConfigProvider.SYSTEM_UI))
        assertTrue(CameraHostPolicy.allowsPackageOnSdk(36, ConfigProvider.CAMERA))
        assertTrue(CameraHostPolicy.allowsPackageOnSdk(37, ConfigProvider.SYSTEM_UI))
        assertTrue(CameraHostPolicy.allowsPackageOnSdk(37, ConfigProvider.EXPERT))

        assertFalse(CameraHostPolicy.isReviewedSdk(35))
        assertTrue(CameraHostPolicy.isReviewedSdk(36))
        assertTrue(CameraHostPolicy.isReviewedSdk(37))

        assertTrue(
            CameraHostPolicy.isSupportedConfiguration(
                sdkInt = 35,
                reviewed = false,
                fullContract = false,
                resumeContract = true,
                hasShutterMenu = false,
            ),
        )
        assertTrue(
            CameraHostPolicy.isSupportedConfiguration(
                sdkInt = 36,
                reviewed = true,
                fullContract = false,
                resumeContract = false,
                hasShutterMenu = true,
            ),
        )
        assertFalse(
            CameraHostPolicy.isSupportedConfiguration(
                sdkInt = 36,
                reviewed = true,
                fullContract = false,
                resumeContract = false,
                hasShutterMenu = false,
            ),
        )
        assertTrue(
            CameraHostPolicy.isSupportedConfiguration(
                sdkInt = 37,
                reviewed = true,
                fullContract = false,
                resumeContract = false,
                hasShutterMenu = false,
            ),
        )
    }

    @Test
    fun smartCaptureSupportsOnlyMainAndRecorderWithoutDexKit() {
        val name = ConfigProvider.SMART_CAPTURE
        assertTrue(name in ConfigProvider.HOSTS.orEmpty())
        assertFalse(name in DexKitConfig.HOSTS)
        assertTrue(CameraHostPolicy.allowsProcess(name, name))
        assertTrue(CameraHostPolicy.allowsProcess(name, "$name:screenrecorder"))
        for (suffix in listOf("aiselect", "aidrawing", "settings", "tileservice", "screenrecorder:other")) {
            assertFalse(CameraHostPolicy.allowsProcess(name, "$name:$suffix"))
        }
        assertFalse(CameraHostPolicy.allowsProcess(name, null))
        for (other in listOf(ConfigProvider.CAMERA, ConfigProvider.SYSTEM_UI, "example.camera")) {
            assertTrue(CameraHostPolicy.allowsProcess(other, other))
            assertFalse(CameraHostPolicy.allowsProcess(other, "$other:screenrecorder"))
            assertFalse(CameraHostPolicy.allowsProcess(other, name))
        }
        for (sdk in 34..38) {
            assertEquals(sdk >= 35, CameraHostPolicy.allowsPackageOnSdk(sdk, name))
            assertEquals(sdk >= 35, CameraHostPolicy.isSupportedConfiguration(
                sdk, false, false, false, false, packageName = name,
            ))
        }
    }

    @Test
    fun mainActivityStatusIncludesSystemUiOnFullMode() {
        val fullHosts = MainActivity.statusHosts(startupOnly = false)
        assertTrue(ConfigProvider.CAMERA in fullHosts)
        assertTrue(ConfigProvider.SMART_CAPTURE in fullHosts)
        assertTrue(ConfigProvider.ASSISTANT in fullHosts)
        assertTrue(ConfigProvider.EXPERT in fullHosts)
        assertTrue(ConfigProvider.SYSTEM_UI in fullHosts)

        val startupHosts = MainActivity.statusHosts(startupOnly = true)
        assertEquals(listOf(ConfigProvider.CAMERA, ConfigProvider.SMART_CAPTURE), startupHosts)
    }
}
