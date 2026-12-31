package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
import android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** 表示言語に依存しない物理レンズの分類。 */
internal sealed interface LensBadge {
    data object Front : LensBadge
    data object UltraWide : LensBadge
    data object Wide : LensBadge
    data class Tele(val nominalZoom: Int) : LensBadge
    data class SuperTele(val nominalZoom: Int) : LensBadge
    data class FocalLength(val millimeters: Float) : LensBadge
}

internal object ActiveLensClassifier {
    val tele3xRange = 2.4f..3.8f

    fun classify(
        lensFacing: Int?,
        focalRatio: Float?,
        wideRatio: Float?,
        focalLengthMm: Float?,
    ): LensBadge? {
        if (lensFacing == LENS_FACING_FRONT) return LensBadge.Front
        val ratio = if (lensFacing == LENS_FACING_BACK && focalRatio != null &&
            wideRatio != null && wideRatio > 0f
        ) focalRatio / wideRatio else Float.NaN
        return when {
            !ratio.isFinite() || ratio <= 0f ->
                focalLengthMm?.takeIf { it.isFinite() && it > 0f }?.let(LensBadge::FocalLength)
            ratio < 0.85f -> LensBadge.UltraWide
            ratio <= 1.7f -> LensBadge.Wide
            ratio < 4.3f -> LensBadge.Tele(if (ratio in tele3xRange) 3 else ratio.roundToInt())
            ratio <= 6.5f -> LensBadge.SuperTele(5)
            ratio in 8f..12f -> LensBadge.SuperTele(10)
            else -> LensBadge.SuperTele(ratio.roundToInt())
        }
    }

    /** 背面の論理カメラが公開されていない場合は、超広角と広角の間隔から基準を推定する。 */
    fun estimateWideRatio(rearRatios: Collection<Float>): Float? {
        val ratios = rearRatios.filter { it.isFinite() && it > 0f }.distinct().sorted()
        if (ratios.size < 2) return null
        return if (ratios[0] / ratios[1] in 0.45f..<0.85f) ratios[1] else ratios[0]
    }

    /** 独自キーが有効なフレームでは、標準キーの読み出しも省く。 */
    inline fun resolvePhysicalId(
        runningPhysicalId: Any?,
        currentCameraId: String?,
        activePhysicalId: () -> String?,
    ): String? {
        val running = when (runningPhysicalId) {
            is ByteArray -> {
                val end = runningPhysicalId.indexOf(0)
                runningPhysicalId.decodeToString(endIndex = if (end < 0) runningPhysicalId.size else end)
            }
            is IntArray -> runningPhysicalId.singleOrNull()?.toString()
            is Int, is Long -> runningPhysicalId.toString()
            is String -> runningPhysicalId.substringBefore('\u0000')
            else -> null
        }
        return validId(running) ?: validId(activePhysicalId()) ?: validId(currentCameraId)
    }

    private fun validId(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith('-') && '\uFFFD' !in it }
}

/** 横向きのときは倍率または焦点距離だけを表示する。 */
internal fun LensBadge.compactLabel(): String = when (this) {
    LensBadge.Front -> "F"
    LensBadge.UltraWide -> "0.6x"
    LensBadge.Wide -> "1x"
    is LensBadge.Tele -> "${nominalZoom}x"
    is LensBadge.SuperTele -> "${nominalZoom}x"
    is LensBadge.FocalLength -> String.format(Locale.ROOT, "%.1fmm", millimeters)
}

/** アイコン列の向きを優先し、空のときは補助ボタンや親コンテナの回転から向きを補う。 */
internal fun resolveIndicatorRotation(
    iconRotation: Float?,
    fallbackButtonRotation: Float?,
    ancestorRotation: Float,
): Float = iconRotation ?: fallbackButtonRotation ?: if (ancestorRotation == 0f) 0f else -ancestorRotation

internal fun isQuarterTurnRotation(rotation: Float): Boolean {
    val normalized = ((rotation % 360f) + 360f) % 360f
    return abs(normalized - 90f) < 45f || abs(normalized - 270f) < 45f
}

/** 横向きでは文字幅の切り上げに備えて余白を残し、収まらない場合だけ縮める。 */
internal fun computeCompactTextScaleX(availablePx: Int, measuredWidthPx: Float, marginPx: Int): Float {
    val usable = availablePx - marginPx
    return if (usable > 0 && measuredWidthPx > usable) usable / measuredWidthPx else 1f
}

internal data class LensIndicatorPlacement(val x: Float, val y: Float)

/** 回転後の見た目の開始辺を揃え、重なりや見切れがあるときは表示しない。 */
internal fun computeLensIndicatorPlacement(
    areaWidth: Int,
    areaHeight: Int,
    pillWidth: Int,
    pillHeight: Int,
    start: Int,
    rotation: Float,
    rtl: Boolean,
    iconEdges: IntArray,
    edgeCount: Int,
    gap: Int,
): LensIndicatorPlacement? {
    val quarterTurn = isQuarterTurnRotation(rotation)
    val visualWidth = if (quarterTurn) pillHeight else pillWidth
    val visualHeight = if (quarterTurn) pillWidth else pillHeight
    if (visualWidth <= 0 || visualHeight <= 0 || start + visualWidth > areaWidth || visualHeight > areaHeight) {
        return null
    }
    val left = if (rtl) areaWidth - start - visualWidth else start
    if (!hasLensIndicatorSpace(left, visualWidth, iconEdges, edgeCount, gap, rtl)) return null
    return LensIndicatorPlacement(left - (pillWidth - visualWidth) / 2f, (areaHeight - pillHeight) / 2f)
}

/** 親ビュー内の左端と右端を交互に格納した配列のうち、今回の描画で記録した範囲だけを使う。 */
internal fun hasLensIndicatorSpace(
    pillLeft: Int,
    pillWidth: Int,
    iconEdges: IntArray,
    edgeCount: Int,
    gap: Int,
    rtl: Boolean,
): Boolean {
    if (edgeCount == 0) return true
    var minLeft = iconEdges[0]
    var maxRight = iconEdges[1]
    for (index in 2 until edgeCount step 2) {
        minLeft = minOf(minLeft, iconEdges[index])
        maxRight = maxOf(maxRight, iconEdges[index + 1])
    }
    return hasLensIndicatorSpace(pillLeft.toFloat(), pillWidth, minLeft.toFloat(), maxRight - minLeft, gap, rtl)
}

/** 開始側から見て、ラベルの終端とアイコン列の先頭の間に余白を確保する。 */
internal fun hasLensIndicatorSpace(
    pillLeft: Float,
    pillWidth: Int,
    iconsLeft: Float,
    iconsWidth: Int,
    gap: Int,
    rtl: Boolean,
): Boolean =
    if (rtl) pillLeft - (iconsLeft + iconsWidth) >= gap else iconsLeft - (pillLeft + pillWidth) >= gap
