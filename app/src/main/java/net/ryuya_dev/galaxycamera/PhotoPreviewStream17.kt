package net.ryuya_dev.galaxycamera

import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log

/* Changes the producer buffer before the stock preview surface and session are configured. */
class PhotoPreviewStream17(runtime: HostRuntime, camera: CameraHooks17) {
    private val runtime: HostRuntime
    private val camera: CameraHooks17
    private lateinit var nativeResolutions: Map<String, Any>
    private val selectedSizes = ConcurrentHashMap<Size, Size>()

    init {
        this.runtime = runtime
        this.camera = camera
    }

    @Throws(Exception::class)
    fun install() {
        val surfaceManager = DexSymbols.findClass("vb.g", false, runtime.loader)
        val resolution = DexSymbols.findClass("l9.a2", false, runtime.loader)
        nativeResolutions = requireNotNull(resolution.enumConstants).associateBy { (it as Enum<*>).name }
        ModernHook.deoptimize(
            Reflect.method(
                surfaceManager,
                "a",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )!!,
        )
        ModernHook.deoptimize(
            Reflect.method(
                DexSymbols.findClass("vb.c", false, runtime.loader),
                "k",
                Rect::class.java,
                resolution,
            )!!,
        )
        // Photo's deferred-surface profile otherwise replaces the chosen dimensions with 1920x1440.
        ModernHook.findAndHookMethod(
            DexSymbols.findClass("gd.i", false, runtime.loader),
            "p",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    if (
                        call.hasThrowable() ||
                            call.getResult() == null ||
                            !runtime.enabled(ConfigProvider.LIGHT_PREVIEW) ||
                            camera.mode() != 0 ||
                            !camera.rearCamera()
                    )
                        return
                    try {
                        val original = call.getResult()
                        val size =
                            Size(
                                Reflect.call(original!!, "m") as Int,
                                Reflect.call(original!!, "d") as Int,
                            )
                        val selected = selectedSizes.computeIfAbsent(size, ::choose)
                        if (selected == size) return
                        val profile = checkNotNull(nativeResolutions[resolutionName(selected)])
                        runtime.guard.arm()
                        call.setResult(profile)
                    } catch (unsupported: Exception) {
                        ModernHook.log("Photo preview profile: keeping native size")
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            surfaceManager,
            "a",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    if (!runtime.enabled(ConfigProvider.LIGHT_PREVIEW) || camera.mode() != 0) return
                    try {
                        val settings = Reflect.get(Reflect.get(call.thisObject!!, "a")!!, "j")
                        if (Reflect.call(settings!!, "f") as Int != 0) return
                        val requested = Size(call.args[0] as Int, call.args[1] as Int)
                        val selected = selectedSizes.computeIfAbsent(requested, ::choose)
                        if (selected == requested) return
                        runtime.guard.arm()
                        call.args[0] = selected.width
                        call.args[1] = selected.height
                    } catch (unsupported: Exception) {
                        ModernHook.log("Photo preview stream: keeping native size")
                    }
                }

                @Throws(Exception::class)
                override fun afterHookedMethod(call: ModernHook.Param) {
                    if (
                        !call.hasThrowable() &&
                            runtime.enabled(ConfigProvider.LIGHT_PREVIEW) &&
                            camera.mode() == 0
                    )
                        ModernHook.log(
                            "Photo preview configured: " + Reflect.get(call.thisObject!!, "k"),
                        )
                }
            },
        )
    }

    @Throws(Exception::class)
    private fun choose(requested: Size): Size {
        val characteristics = camera.cameraCharacteristics("20") ?: return requested
        val outputs =
            characteristics.get<StreamConfigurationMap?>(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
            )
        if (outputs == null) return requested
        val sizes = outputs.getOutputSizes<SurfaceTexture?>(SurfaceTexture::class.java)
        if (sizes == null) return requested
        return PreviewPolicy.selectLightweightSize(
            requested,
            sizes,
            { resolutionName(it) in nativeResolutions },
            { outputs.getOutputMinFrameDuration(SurfaceTexture::class.java, it) },
        )
    }

    private fun resolutionName(size: Size) = "RESOLUTION_${size.width}X${size.height}"
}
