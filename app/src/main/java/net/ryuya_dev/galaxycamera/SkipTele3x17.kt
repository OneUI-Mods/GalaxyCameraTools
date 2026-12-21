package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CaptureRequest.Key
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.INITIAL_ZOOM_RATIO_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.MACRO_INITIAL_ZOOM_RATIO
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.RANGE_SENSOR_MODE_ENABLED
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.RANGE_SENSOR_MODE_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.SPECIAL_IMAGE_QUALITY_POLICY_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.applySpecialImageQualityPolicy
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.isInitialZoomRatioKey
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.isPolicyKey
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.isRangeSensorModeKey
import net.ryuya_dev.galaxycamera.compat.DexSymbols

/** セッションの画質設定を更新し、マクロ時はレーザー AF の設定も維持する。 */
internal class SkipTele3x17(
    private val rt: HostRuntime,
    private val isMacroActive: () -> Boolean,
) {
    fun install() {
        if (!UltraTeleDeviceSupport.isSupported(rt.context)) return
        val maker = DexSymbols.findClass("com.samsung.android.camera.core2.maker.MakerBase", false, rt.loader)
        val policyKey = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY, CameraMetadataTypes.long)
        val rangeSensorKey = Key(RANGE_SENSOR_MODE_KEY, CameraMetadataTypes.integer)
        val initialZoomRatioKey = Key(INITIAL_ZOOM_RATIO_KEY, CameraMetadataTypes.float)
        ModernHook.findAndHookMethod(
            maker, "setSessionKeys", Map::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    if (!rt.guard.allowed()) return
                    val keys = param.args[0] as? Map<*, *> ?: return
                    val skipTele3x = rt.enabled(ConfigProvider.SKIP_TELE_3X)
                    val macroActive = isMacroActive()
                    val current = keys.entries.firstOrNull { isPolicyKey(it.key) }?.value as? Long
                    val newVal = applySpecialImageQualityPolicy(current, skipTele3x, macroActive)
                    val needsRangeSensor = macroActive &&
                        keys.entries.firstOrNull { isRangeSensorModeKey(it.key) }?.value != RANGE_SENSOR_MODE_ENABLED
                    // 最初のレンズ選択にだけ初期倍率を使い、撮影中のズーム操作は制限しない。
                    val needsInitialZoom = macroActive &&
                        keys.entries.firstOrNull { isInitialZoomRatioKey(it.key) }?.value != MACRO_INITIAL_ZOOM_RATIO
                    if (newVal == (current ?: 0L) && !needsRangeSensor && !needsInitialZoom) return
                    val rewritten = Tele3xSkipPolicy.rewriteSessionKeys(
                        keys, skipTele3x, policyKey, macroActive, rangeSensorKey, initialZoomRatioKey,
                    )
                    rt.guard.arm()
                    param.args[0] = rewritten
                    ModernHook.log("Session skip3x=$skipTele3x macro=$macroActive policy=0x${newVal.toString(16)}")
                }
            },
        )
        // セッション作成後に純正が個別に設定を書き戻しても、マクロ中は測距を止めない。
        ModernHook.findAndHookMethod(
            maker, "setPublicSetting", Key::class.java, Any::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val key = param.args[0]
                    if (isRangeSensorModeKey(key)) {
                        if (!rt.guard.allowed() || !isMacroActive() || param.args[1] == RANGE_SENSOR_MODE_ENABLED) return
                        rt.guard.arm()
                        param.args[1] = RANGE_SENSOR_MODE_ENABLED
                        return
                    }
                    if (!isPolicyKey(key) || !rt.guard.allowed()) return
                    val skipTele3x = rt.enabled(ConfigProvider.SKIP_TELE_3X)
                    val macroActive = isMacroActive()
                    if (!skipTele3x && !macroActive) return
                    val current = param.args[1] as? Long
                    val newVal = applySpecialImageQualityPolicy(current, skipTele3x, macroActive)
                    if (current == newVal) return
                    rt.guard.arm()
                    param.args[1] = newVal
                    ModernHook.log("Public skip3x=$skipTele3x macro=$macroActive policy=0x${newVal.toString(16)}")
                }
            },
        )
    }
}
