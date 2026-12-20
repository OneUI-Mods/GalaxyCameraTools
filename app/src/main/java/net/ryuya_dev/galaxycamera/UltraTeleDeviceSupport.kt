package net.ryuya_dev.galaxycamera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.HardwareProbe

/** プロセスごとに参照可能な背面カメラを調べ、設定画面とフックで判定を共有する。 */
internal object UltraTeleDeviceSupport {
    @Volatile private var supported: Boolean? = null

    fun isSupported(context: Context): Boolean {
        supported?.let { return it }
        if (!UltraTeleDevicePolicy.isSamsungBrand(Build.MANUFACTURER, Build.BRAND)) return false
        val probe = runCatching { probeRearCameras(context) }.getOrDefault(HardwareProbe.UNAVAILABLE)
        return UltraTeleDevicePolicy.isSupportedDevice(Build.MANUFACTURER, Build.BRAND, Build.MODEL, probe)
            .also { supported = it }
    }

    private fun probeRearCameras(context: Context): HardwareProbe {
        val manager = context.getSystemService(CameraManager::class.java) ?: return HardwareProbe.UNAVAILABLE
        return probeRearCameras(manager.cameraIdList) { id ->
            resolveTeleBand(id, manager::getCameraCharacteristics)
        }
    }

    internal fun probeRearCameras(
        cameraIds: Array<out String>,
        bandFor: (String) -> Tele3xSkipPolicy.TeleBand?,
    ): HardwareProbe {
        for (id in cameraIds) {
            if (runCatching { bandFor(id) }.getOrNull() != null) return HardwareProbe.SUPPORTED
        }
        // 非特権アプリには超広角・広角しか公開されない場合があるため、型番判定に委ねる。
        return HardwareProbe.UNAVAILABLE
    }

    /** 型番で対応と判定した場合も、実際に使うカメラの望遠域は必ず実測値から求める。 */
    fun resolveTeleBand(
        id: String,
        characteristicsLookup: (String) -> CameraCharacteristics?,
    ): Tele3xSkipPolicy.TeleBand? {
        val logical = characteristicsLookup(id) ?: return null
        val facing = logical.get(CameraCharacteristics.LENS_FACING)
        if (facing != CameraCharacteristics.LENS_FACING_BACK) return null
        val physicalIds = logical.physicalCameraIds
        if (physicalIds.size < 2) return null
        val reference = focalRatio(logical) ?: return null
        val ratios = physicalIds.mapNotNull { physicalId ->
            // 一部の物理カメラが非公開でも、残りのレンズは調べる。
            val ratio = runCatching { characteristicsLookup(physicalId)?.let(::focalRatio) }.getOrNull()
                ?: return@mapNotNull null
            (ratio / reference).takeIf { it.isFinite() && it > 0f }
        }
        return Tele3xSkipPolicy.resolveTeleBand(ratios)
    }

    private fun focalRatio(characteristics: CameraCharacteristics): Float? {
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull() ?: return null
        val width = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return null
        if (focal <= 0f || width <= 0f) return null
        return (focal / width).takeIf { it.isFinite() && it > 0f }
    }
}
