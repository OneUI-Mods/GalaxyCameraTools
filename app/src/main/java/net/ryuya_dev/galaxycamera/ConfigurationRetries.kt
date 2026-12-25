package net.ryuya_dev.galaxycamera

/** 設定取得と監視登録の両方に成功したときだけ、連続失敗回数をリセットする。 */
internal class ConfigurationRetries {
    private var failures = 0

    fun succeeded() {
        failures = 0
    }

    fun nextDelay(): Long? {
        if (failures >= 6) return null
        failures++
        return minOf(200L shl failures, 5000L)
    }
}
