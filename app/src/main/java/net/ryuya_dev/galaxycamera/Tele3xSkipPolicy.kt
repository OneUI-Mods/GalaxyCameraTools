package net.ryuya_dev.galaxycamera

/** 広角を1倍とした物理レンズの倍率から、自動切り替えを止める範囲を決める。 */
internal object Tele3xSkipPolicy {
    data class TeleBand(val minZoom: Float, val nextLensZoom: Float)

    fun resolveTeleBand(physicalRatios: Collection<Float>): TeleBand? {
        val tele3x = physicalRatios.filter { it in 2.4f..3.8f }.minOrNull() ?: return null
        val rawNext = physicalRatios.filter { it.isFinite() && it >= 4.3f }.minOrNull() ?: return null
        // 実測値が公称倍率を下回っても、切り替え直前に3倍望遠を許可しない。
        val nextLensZoom =
            when {
                rawNext in 4.3f..6.2f -> rawNext.coerceAtLeast(5f)
                rawNext >= 8.5f -> rawNext.coerceAtLeast(10f)
                else -> rawNext
            }
        // 純正の切り替えにヒステリシスがあるため、3倍望遠の公称倍率より手前で止める。
        return TeleBand((tele3x - 0.35f).coerceAtLeast(2.2f), nextLensZoom)
    }

    fun shouldDisableDualCamera(enabled: Boolean, zoom: Float, band: TeleBand?): Boolean =
        enabled && band != null && zoom.isFinite() && zoom >= band.minZoom && zoom < band.nextLensZoom
}
