package net.ryuya_dev.galaxycamera

import kotlin.jvm.JvmStatic
import kotlin.math.abs
import kotlin.math.max

/** レンズ切り替え時の画角と、プレビュー倍率の許容誤差を扱う。 */
object LensPreviewGeometry {
    @JvmStatic
    fun matchesTargetZoom(observed: Float, target: Float): Boolean =
        observed.isFinite() && target.isFinite() &&
            abs(observed - target) <= max(0.03f, abs(target) * 0.035f)

    @JvmStatic
    fun snapshotScale(from: Float, current: Float): Float {
        return current / from
    }

    @JvmStatic
    fun incomingScale(target: Float, current: Float): Float {
        return max(1f, current / target)
    }
}

/** 目標倍率への到着と、端末側の倍率制限による手前での収束を判定する。 */
internal class ZoomArrivalTracker(private val from: Float, private val target: Float) {
    private var previous = Float.NaN
    private var matchingFrames = 0
    private var stableFrames = 0

    fun observe(observed: Float): Boolean {
        matchingFrames =
            if (LensPreviewGeometry.matchesTargetZoom(observed, target)) matchingFrames + 1 else 0
        val moved =
            (target > from && observed > from + 0.01f) ||
                (target < from && observed < from - 0.01f)
        stableFrames =
            if (moved && abs(observed - previous) <= 0.005f) stableFrames + 1 else 0
        previous = observed
        return matchingFrames >= 2 || stableFrames >= 4
    }
}
