package net.ryuya_dev.galaxycamera

import android.content.Context
import java.lang.reflect.Modifier

/** 通常のスクリーンショット音と、カメラを使用していない画面録画の音は維持する。 */
internal enum class SmartCaptureSound {
    FORCE_CHECK, RECORDING, SCREENSHOT;

    inline fun shouldSuppress(
        enabled: Boolean,
        forced: Boolean,
        cameraPreview: () -> Boolean,
        cameraRunning: () -> String,
    ): Boolean = enabled && when (this) {
        FORCE_CHECK -> true
        RECORDING -> cameraPreview() || cameraRunning() == "1"
        SCREENSHOT -> forced
    }
}

internal class SmartCaptureShutter17(private val rt: HostRuntime) {
    private fun resolve(relativeName: String): Class<*>? = runCatching {
        Class.forName("${ConfigProvider.SMART_CAPTURE}.$relativeName", false, rt.loader)
    }.getOrNull()

    private val previewMode = runCatching {
        resolve("baseutil.device.DeviceUtils")?.getDeclaredMethod("isCameraPreviewMode")?.apply {
            check(Modifier.isStatic(modifiers) && returnType == Boolean::class.javaPrimitiveType)
            isAccessible = true
        }
    }.getOrNull()

    fun install(): Boolean {
        var installed = 0
        // バージョンやプロセスによって一部のメソッドだけが存在する場合も個別に登録する。
        fun hook(owner: Class<*>?, name: String, sound: SmartCaptureSound, vararg types: Class<*>) {
            if (owner == null) return
            runCatching {
                val method = owner.getDeclaredMethod(name, *types)
                val forceCheck = sound == SmartCaptureSound.FORCE_CHECK
                check(method.returnType == if (forceCheck) Boolean::class.javaPrimitiveType else Void.TYPE)
                check(Modifier.isStatic(method.modifiers) == (sound != SmartCaptureSound.SCREENSHOT))
                method.isAccessible = true
                ModernHook.hookMethod(method, object : ModernHook.Callback() {
                    override fun beforeHookedMethod(param: ModernHook.Param) {
                        if (!rt.guard.allowed()) return
                        val suppress = sound.shouldSuppress(
                            enabled = rt.enabled(ConfigProvider.SHUTTER_MENU),
                            forced = param.args.getOrNull(1) == true,
                            cameraPreview = { runCatching { previewMode?.invoke(null) == true }.getOrDefault(false) },
                            cameraRunning = { SystemPropertyReader.get("service.camera.running") },
                        )
                        if (!suppress) return
                        rt.guard.arm()
                        param.setResult(if (forceCheck) false else null)
                    }
                })
                installed++
            }
        }

        val recorderName = "screenrecorder.util.ScreenRecorderUtils"
        val recorder = resolve(recorderName)
        hook(resolve("baseutil.feature.FeatureUtils"), "isForceShutterSoundFeatureEnabledOnCameraMode",
            SmartCaptureSound.FORCE_CHECK, Context::class.java)
        hook(recorder, "isForcedToPlayRecordingSound", SmartCaptureSound.FORCE_CHECK, Context::class.java)
        resolve("$recorderName\$SoundType")?.let { soundType ->
            hook(recorder, "playRecordingSound", SmartCaptureSound.RECORDING, Context::class.java, soundType)
            hook(recorder, "playRecordingSoundInternal", SmartCaptureSound.RECORDING, Context::class.java, soundType)
        }
        hook(resolve("baseutil.setting.ScreenshotCaptureSound"), "play", SmartCaptureSound.SCREENSHOT,
            Integer.TYPE, java.lang.Boolean.TYPE)
        if (installed > 0) rt.ready() else rt.report("UNSUPPORTED: smartcapture hooks unavailable")
        return installed > 0
    }
}
