package net.ryuya_dev.galaxycamera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.os.Build

internal object UltraTeleDeviceSupport {
    private val supported by lazy {
        UltraTeleDevicePolicy.isSupportedDevice(
            Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DEVICE,
            SystemPropertyReader.get("ro.product.vendor.device"),
        )
    }

    @Suppress("UNUSED_PARAMETER")
    fun isSupported(context: Context): Boolean = supported

    /** 使用中レンズの分類はコンパニオン非対応機種でも利用する。 */
    fun focalRatio(characteristics: CameraCharacteristics): Float? {
        val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.firstOrNull() ?: return null
        val width = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return null
        if (focal <= 0f || width <= 0f) return null
        return (focal / width).takeIf { it.isFinite() && it > 0f }
    }
}
