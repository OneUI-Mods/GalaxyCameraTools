package net.ryuya_dev.galaxycamera

import kotlin.jvm.JvmStatic
import kotlin.math.max
import kotlin.math.min

/** カメラと Expert RAW でレンズ切り替えの時間を共通化する。 */
object LensMotionTiming {
    @JvmStatic
    fun duration(nativeMillis: Int): Int {
        return max(240, min(520, Math.round(nativeMillis * 0.75f)))
    }

    @JvmStatic
    fun phase(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    @JvmStatic
    fun curveTime(elapsed: Int, duration: Int, nativeDuration: Int): Int {
        if (elapsed <= 0 || nativeDuration <= 0) return 0
        if (duration <= 0 || elapsed >= duration) return nativeDuration
        // 純正カーブには既に緩急があるため、時間軸だけを線形に変換する。
        val t = elapsed / duration.toFloat()
        return Math.round(t * nativeDuration).coerceIn(0, nativeDuration)
    }
}
