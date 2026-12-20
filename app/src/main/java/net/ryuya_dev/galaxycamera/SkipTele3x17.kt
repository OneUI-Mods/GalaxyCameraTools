package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CaptureRequest.Key
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.SPECIAL_IMAGE_QUALITY_POLICY_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.applySpecialImageQualityPolicy
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.isPolicyKey
import net.ryuya_dev.galaxycamera.compat.DexSymbols

/** セッション作成前に、プレビュー・静止画・録画で共通の画質設定を更新する。 */
internal class SkipTele3x17(private val rt: HostRuntime) {
    fun install() {
        if (!UltraTeleDeviceSupport.isSupported(rt.context)) return
        val maker = DexSymbols.findClass("com.samsung.android.camera.core2.maker.MakerBase", false, rt.loader)
        val policyKey = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY, CameraMetadataTypes.long)
        ModernHook.findAndHookMethod(
            maker, "setSessionKeys", Map::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    if (!rt.guard.allowed()) return
                    val keys = param.args[0] as? Map<*, *> ?: return
                    val enabled = rt.enabled(ConfigProvider.SKIP_TELE_3X)
                    val current = keys.entries.firstOrNull { isPolicyKey(it.key) }?.value as? Long
                    val newVal = applySpecialImageQualityPolicy(current, enabled)
                    if (newVal == (current ?: 0L)) return
                    val rewritten = Tele3xSkipPolicy.rewriteSessionKeys(keys, enabled, policyKey)
                    rt.guard.arm()
                    param.args[0] = rewritten
                    ModernHook.log("Skip tele 3x policy: enabled=$enabled; policy=0x${newVal.toString(16)}")
                }
            },
        )
        // セッション設定後に純正が画質ポリシーを再設定した場合も有効ビットを維持する。
        ModernHook.findAndHookMethod(
            maker, "setPublicSetting", Key::class.java, Any::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    if (!isPolicyKey(param.args[0]) || !rt.guard.allowed() || !rt.enabled(ConfigProvider.SKIP_TELE_3X)) return
                    val current = param.args[1] as? Long
                    val newVal = applySpecialImageQualityPolicy(current, true)
                    if (current == newVal) return
                    rt.guard.arm()
                    param.args[1] = newVal
                    ModernHook.log("Skip tele 3x policy: enabled=true; policy=0x${newVal.toString(16)}")
                }
            },
        )
    }
}
