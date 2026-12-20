package net.ryuya_dev.galaxycamera

import android.util.Size
import kotlin.jvm.JvmStatic

/** プレビューのストリーム性能と温度制限を判定する。 */
object PreviewPolicy {
    // 軽度の温度通知ではプレビューとズームの更新頻度を落とさない。
    const val CAMERA_HEAT_LIMIT: Int = 16

    fun isCameraHeatLimited(cameraHeat: Int): Boolean = cameraHeat >= CAMERA_HEAT_LIMIT

    @JvmStatic
    fun selectLightweightSize(
        requested: Size,
        streamSizes: Array<Size>,
        hasNativeProfile: (Size) -> Boolean,
        minimumFrameDuration: (Size) -> Long,
    ): Size {
        val requestedArea = requested.width.toLong() * requested.height
        var best = requested
        var bestArea = 0L
        for (size in streamSizes) {
            val area = size.width.toLong() * size.height
            if (size.width > 1440 || size.height > 1440 ||
                area !in (960L * 720)..(1440L * 1080) || area >= requestedArea ||
                area <= bestArea ||
                size.width.toLong() * requested.height != requested.width.toLong() * size.height ||
                !hasNativeProfile(size) || minimumFrameDuration(size) !in 1L..16666667L
            ) continue
            best = size
            bestArea = area
        }
        return best
    }

    @JvmStatic
    fun eligible(
        enabled: Boolean,
        mode: Int,
        makerType: Int,
        supportsFixed60: Boolean,
        minimumFrameDuration: Long,
        thermalStatus: Int,
    ): Boolean {
        return enabled &&
            mode == 0 &&
            makerType == 1 &&
            supportsFixed60 &&
            minimumFrameDuration > 0 &&
            minimumFrameDuration <= 16666667L &&
            thermalStatus < 3
    }
}
