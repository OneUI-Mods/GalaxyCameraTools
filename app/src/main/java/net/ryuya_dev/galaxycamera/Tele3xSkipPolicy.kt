package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CaptureRequest

/** 純正の画質設定を保ち、コンパニオンと共有するビットだけを変更する。 */
internal object Tele3xSkipPolicy {
    const val HAL_SKIP_TELE_3X_BIT: Long = 1L shl 24
    const val SPECIAL_IMAGE_QUALITY_POLICY_KEY = "samsung.android.control.specialImageQualityPolicy"

    fun applySpecialImageQualityPolicy(current: Long?, skipTele3x: Boolean): Long {
        val base = current ?: 0L
        return if (skipTele3x) base or HAL_SKIP_TELE_3X_BIT else base and HAL_SKIP_TELE_3X_BIT.inv()
    }

    fun isPolicyKey(key: Any?): Boolean =
        key is CaptureRequest.Key<*> && key.name == SPECIAL_IMAGE_QUALITY_POLICY_KEY

    fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: CaptureRequest.Key<Long>,
    ): Map<Any?, Any?> = rewriteSessionKeys(keys, skipTele3x, policyKey, ::isPolicyKey)

    /** キーの照合を分離し、端末に依存するキーを生成せずにコピー処理を検証できるようにする。 */
    internal inline fun rewriteSessionKeys(
        keys: Map<*, *>,
        skipTele3x: Boolean,
        policyKey: Any,
        matches: (Any?) -> Boolean,
    ): Map<Any?, Any?> {
        val key = keys.keys.firstOrNull(matches) ?: policyKey
        return LinkedHashMap<Any?, Any?>(keys.size + 1).apply {
            putAll(keys)
            put(key, applySpecialImageQualityPolicy(keys[key] as? Long, skipTele3x))
        }
    }
}
