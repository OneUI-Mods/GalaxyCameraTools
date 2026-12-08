package net.ryuya_dev.galaxycamera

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
    fun mainActivityStatusIncludesSystemUiOnFullMode() {
        val fullHosts = MainActivity.statusHosts(startupOnly = false)
        assertTrue(ConfigProvider.CAMERA in fullHosts)
        assertTrue(ConfigProvider.ASSISTANT in fullHosts)
        assertTrue(ConfigProvider.EXPERT in fullHosts)
        assertTrue(ConfigProvider.SYSTEM_UI in fullHosts)

        val startupHosts = MainActivity.statusHosts(startupOnly = true)
        assertEquals(listOf(ConfigProvider.CAMERA), startupHosts)
    }
}
