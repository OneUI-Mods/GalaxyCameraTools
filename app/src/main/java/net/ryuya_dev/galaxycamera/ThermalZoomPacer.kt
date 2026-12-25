package net.ryuya_dev.galaxycamera

/** 表示用のサンプルと最終倍率を維持し、途中のカメラ要求だけを間引く。 */
internal class ThermalZoomPacer {
    private var lastRequestNanos = Long.MIN_VALUE
    private var lastPreviewFrame = Long.MIN_VALUE

    fun accept(previewFrame: Long, nowNanos: Long, finished: Boolean): Boolean {
        if (!finished && lastRequestNanos != Long.MIN_VALUE && previewFrame == lastPreviewFrame &&
            nowNanos - lastRequestNanos < MAX_WAIT_NANOS
        ) return false
        lastPreviewFrame = previewFrame
        lastRequestNanos = nowNanos
        return true
    }

    private companion object {
        // レンズ切り替えで結果通知が一時停止しても、最新の倍率を受け付ける。
        const val MAX_WAIT_NANOS = 96_000_000L
    }
}
