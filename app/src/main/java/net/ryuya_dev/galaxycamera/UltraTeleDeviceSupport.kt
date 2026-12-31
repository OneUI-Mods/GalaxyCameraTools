package net.ryuya_dev.galaxycamera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.RearCamera
import net.ryuya_dev.galaxycamera.UltraTeleDevicePolicy.Support

internal object UltraTeleDeviceSupport {
    /** 権限やカメラサービスの一時的な状態をプロセス全体に記憶しない。 */
    fun detect(context: Context): Support = runCatching {
        val manager = context.getSystemService(CameraManager::class.java) ?: return Support.NONE
        UltraTeleDevicePolicy.detect(manager.cameraIdList) { id ->
            val lens = manager.getCameraCharacteristics(id)
            if (lens.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) null
            else RearCamera(focalRatio(lens), lens.physicalCameraIds)
        }
    }.getOrDefault(Support.NONE)

    /** 使用中レンズの分類はコンパニオン非対応機種でも利用する。 */
    fun focalRatio(characteristics: CameraCharacteristics): Float? {
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull() ?: return null
        val width = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return null
        if (focal <= 0f || width <= 0f) return null
        return (focal / width).takeIf { it.isFinite() && it > 0f }
    }
}
