package net.ryuya_dev.galaxycamera

import kotlin.jvm.JvmStatic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** カメラと Expert RAW でレンズ切り替えの時間と画角の変化を共通化する。 */
object LensMotionTiming {
    /** 実写のフレームが少ないときも初動を追えるよう、倍率比に応じて移動時間を延ばす。 */
    @JvmStatic
    fun durationForZoom(from: Float, to: Float): Int {
        if (!validZoom(from) || !validZoom(to) || from == to) return 280
        val span = abs(ln(to.toDouble() / from)).toFloat()
        return Math.round(230f + 92f * span).coerceIn(260, 430)
    }

    @JvmStatic
    fun duration(nativeMillis: Int): Int = Math.round(nativeMillis * 0.65f).coerceIn(240, 420)

    /**
     * 制御点を (1/3, 0.75) と (2/3, 0.999) にした3次ベジェ曲線。
     * 時間軸を等分して経過率を直接使い、序盤の進みを抑えながら終盤まで滑らかに減速する。
     * 終点にわずかな傾きを残し、細かく刻んでも丸めで早く停止しないようにする。
     */
    @JvmStatic
    fun phase(fraction: Float): Float {
        if (fraction.isNaN() || fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        val t = fraction.toDouble()
        val u = 1.0 - t
        return (3 * u * u * t * 0.75 + 3 * u * t * t * 0.999 + t * t * t).toFloat()
    }

    /** 同じ倍率比を往復したとき、各時点での画角の変化率が等しくなるよう補間する。 */
    @JvmStatic
    fun zoomAt(from: Float, to: Float, fraction: Float): Float {
        if (!validZoom(from)) return if (validZoom(to)) to else 1f
        if (!validZoom(to) || from == to || fraction.isNaN() || fraction <= 0f) return from
        if (fraction >= 1f) return to
        val start = ln(from.toDouble())
        val end = ln(to.toDouble())
        return exp(start + (end - start) * phase(fraction)).toFloat()
    }

    private fun validZoom(zoom: Float): Boolean = zoom.isFinite() && zoom > 0f

    /** 連続タップ時は、目標とほぼ同じ場合を除き、直前に表示した倍率から移動する。 */
    internal fun startZoom(from: Float, to: Float, currentZoom: Float?): Float =
        currentZoom?.takeIf { validZoom(it) && abs(it - to) > 0.001f } ?: from

    /** 拡大中だけ鮮明な画像にぼかしを重ね、レンズ間の視差を目立ちにくくする。 */
    @JvmStatic
    fun zoomInBlurAlpha(from: Float, to: Float, fraction: Float): Float {
        if (!validZoom(from) || !validZoom(to) || to <= from ||
            !fraction.isFinite() || fraction <= 0f || fraction >= 1f
        ) return 0f
        val span = ln(to.toDouble() / from).toFloat()
        val peak = min(0.48f, 0.14f + span * 0.22f)
        return peak * sin(PI * fraction).pow(1.2).toFloat()
    }

    /** 補間後の倍率ではなく、移動時間の経過率でフェードの開始を決める。 */
    @JvmStatic
    fun shouldStartOverlapFade(
        travelFraction: Float,
        previewReady: Boolean,
        zoomOut: Boolean,
    ): Boolean = previewReady && travelFraction >= (if (zoomOut) 0.45f else 0.52f)

    @JvmStatic
    fun curveTime(elapsed: Int, duration: Int, nativeDuration: Int): Int {
        if (elapsed <= 0 || nativeDuration <= 0) return 0
        if (duration <= 0 || elapsed >= duration) return nativeDuration
        // 純正処理へ戻すときだけ、経過時間を元のカーブの時間軸に変換する。
        val t = elapsed / duration.toFloat()
        return Math.round(t * nativeDuration).coerceIn(0, nativeDuration)
    }
}
