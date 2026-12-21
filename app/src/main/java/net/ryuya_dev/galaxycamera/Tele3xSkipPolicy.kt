package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CaptureRequest

/** 純正の画質設定を保ち、マクロ時は超広角で撮影を開始してレーザー AF を有効に保つ。 */
internal object Tele3xSkipPolicy {
    const val HAL_SKIP_TELE_3X_BIT: Long = 1L shl 24
    const val HAL_MACRO_MODE_BIT: Long = 1L shl 25
    const val SPECIAL_IMAGE_QUALITY_POLICY_KEY = "samsung.android.control.specialImageQualityPolicy"
    const val RANGE_SENSOR_MODE_KEY = "samsung.android.control.rangeSensorMode"
    const val INITIAL_ZOOM_RATIO_KEY = "samsung.android.control.initialZoomRatio"
    const val MACRO_INITIAL_ZOOM_RATIO = 0.6f

    // AF の HAL は 2 で測距センサーを停止する。2 未満の有効値のうち既定の 0 を使う。
    const val RANGE_SENSOR_MODE_ENABLED = 0

    fun applySpecialImageQualityPolicy(current: Long?, skipTele3x: Boolean, macroMode: Boolean = false): Long {
        val base = (current ?: 0L) and (HAL_SKIP_TELE_3X_BIT or HAL_MACRO_MODE_BIT).inv()
        return when {
            macroMode -> base or HAL_MACRO_MODE_BIT
            skipTele3x -> base or HAL_SKIP_TELE_3X_BIT
            else -> base
        }
    }

    fun isPolicyKey(key: Any?): Boolean =
        key is CaptureRequest.Key<*> && key.name == SPECIAL_IMAGE_QUALITY_POLICY_KEY

    fun isRangeSensorModeKey(key: Any?): Boolean =
        key is CaptureRequest.Key<*> && key.name == RANGE_SENSOR_MODE_KEY

    fun isInitialZoomRatioKey(key: Any?): Boolean =
        key is CaptureRequest.Key<*> && key.name == INITIAL_ZOOM_RATIO_KEY

    fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: CaptureRequest.Key<Long>,
        macroMode: Boolean = false,
        rangeSensorKey: CaptureRequest.Key<Int>? = null,
    ): Map<Any?, Any?> = rewriteSessionKeys(
        keys, skipTele3x, policyKey, macroMode, rangeSensorKey, initialZoomRatioKey = null,
    )

    fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: CaptureRequest.Key<Long>,
        macroMode: Boolean = false,
        rangeSensorKey: CaptureRequest.Key<Int>? = null,
        initialZoomRatioKey: CaptureRequest.Key<Float>? = null,
    ): Map<Any?, Any?> = rewriteSessionKeys(
        keys, skipTele3x, policyKey, macroMode, rangeSensorKey, initialZoomRatioKey, matches = ::isPolicyKey,
    )

    // 照合関数を第 4 引数に渡す既存の呼び出しも受け付ける。
    internal inline fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: Any,
        matches: (Any?) -> Boolean,
    ): Map<Any?, Any?> = rewriteSessionKeys(keys, skipTele3x, policyKey, false, matches)

    // 第 5 引数に画質設定の照合関数を渡す呼び出しでは、測距センサーの設定を変更しない。
    internal inline fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: Any,
        macroMode: Boolean,
        matches: (Any?) -> Boolean,
    ): Map<Any?, Any?> = rewriteSessionKeys(keys, skipTele3x, policyKey, macroMode, null, matches = matches)

    // 第 6、第 7 引数に測距センサーと画質設定の照合関数を渡す呼び出しを維持する。
    internal inline fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: Any,
        macroMode: Boolean,
        rangeSensorKey: Any?,
        matchesRangeSensor: (Any?) -> Boolean = ::isRangeSensorModeKey,
        matches: (Any?) -> Boolean,
    ): Map<Any?, Any?> = rewriteSessionKeys(
        keys, skipTele3x, policyKey, macroMode, rangeSensorKey, initialZoomRatioKey = null,
        matchesRangeSensor = matchesRangeSensor, matches = matches,
    )

    /** キーの照合を分離し、端末に依存するキーを生成せずにコピー処理を検証できるようにする。 */
    internal inline fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: Any,
        macroMode: Boolean,
        rangeSensorKey: Any?,
        initialZoomRatioKey: Any? = null,
        matchesRangeSensor: (Any?) -> Boolean = ::isRangeSensorModeKey,
        matchesInitialZoomRatio: (Any?) -> Boolean = ::isInitialZoomRatioKey,
        matches: (Any?) -> Boolean,
    ): Map<Any?, Any?> {
        val key = keys.keys.firstOrNull(matches) ?: policyKey
        return LinkedHashMap<Any?, Any?>(keys.size + 3).apply {
            putAll(keys)
            put(key, applySpecialImageQualityPolicy(keys[key] as? Long, skipTele3x, macroMode))
            if (macroMode && rangeSensorKey != null) {
                val sensorKey = keys.keys.firstOrNull(matchesRangeSensor) ?: rangeSensorKey
                put(sensorKey, RANGE_SENSOR_MODE_ENABLED)
            }
            if (macroMode && initialZoomRatioKey != null) {
                val zoomKey = keys.keys.firstOrNull(matchesInitialZoomRatio) ?: initialZoomRatioKey
                put(zoomKey, MACRO_INITIAL_ZOOM_RATIO)
            }
        }
    }
}
