package net.ryuya_dev.galaxycamera

import android.app.Activity
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureRequest.Builder
import android.hardware.camera2.CaptureRequest.Key
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Bundle
import android.os.Handler
import android.os.PowerManager
import android.os.PowerManager.OnThermalStatusChangedListener
import android.os.SystemClock
import android.util.Pair
import android.util.Range
import android.util.Size
import net.ryuya_dev.galaxycamera.compat.CameraDexResolvers
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.compat.HookFeature
import io.github.libxposed.api.XposedInterface.Chain
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Arrays
import java.util.Collections
import java.util.HashMap
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.BiConsumer
import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized
import kotlin.math.log
import kotlin.math.max

/** Android 17 のカメラで、契約を満たす機能だけを登録する。 */
class CameraHooks17(runtime: HostRuntime) {
    private val rt: HostRuntime
    @Volatile private var activity: WeakReference<Activity?> = WeakReference<Activity?>(null)

    private class SavedPreviewFps {
        var ownsGlobal = false
        var global: Range<Int>? = null
        val physical = HashMap<String, Range<Int>?>()
    }

    private val previewOverrides = Collections.synchronizedMap(
        WeakHashMap<Builder, SavedPreviewFps>(),
    )
    private val previewSupport: MutableMap<String?, MutableMap<Size?, Boolean?>?> =
        ConcurrentHashMap<String?, MutableMap<Size?, Boolean?>?>()
    @Volatile private var thermalStatus: Int = 0
    private var nextStatisticsRead: Long = 0
    private val previewListeners = CopyOnWriteArrayList<BiConsumer<Any?, TotalCaptureResult>>()
    private val pauseListeners = CopyOnWriteArrayList<Runnable>()
    private val physicalFpsSupport: MutableMap<String?, Boolean?> =
        ConcurrentHashMap<String?, Boolean?>()
    private var reportedCameraId: String? = null
    private var reportedPreviewSize: Size? = null
    @Volatile private var reportedHeat: Int = -1
    @Volatile private var reportedHighRate: Boolean = false
    @Volatile private var sampledHeat: Int = 0
    @Volatile var previewFrameNumber: Long = Long.MIN_VALUE
        private set
    private val capabilities = ConcurrentHashMap<String, CameraCharacteristics>()
    private var settingsKey: Class<*>? = null
    private var cameraSettings: Field? = null
    private var readMode: Method? = null
    private var modeKey: Any? = null
    private var stream: String = ""
    private var firstTimestamp: Long = 0
    private var lastTimestamp: Long = 0
    private var firstFrame: Long = 0
    private var samples: Int = 0
    @Volatile private var zoomUntil: Long = 0
    private var zoomLastTimestamp: Long = 0
    private var zoomIntervals: Long = 0
    private var zoomTotalNanos: Long = 0
    private var zoomSlowIntervals: Long = 0
    private var zoomLastResult: TotalCaptureResult? = null

    init {
        rt = runtime
    }

    private var indicator: ActiveLensIndicator17? = null
    @Volatile private var skipTele: SkipTele3x17? = null
    @Volatile private var flashFocus: FlashFocus17? = null
    @Volatile private var panelLight: CameraPanelLight17? = null
    @Volatile private var fpsInstalled = false

    internal fun install(
        reviewed: Boolean,
        features: Set<HookFeature>,
        withResumeOptimization: Boolean,
    ): Boolean {
        fun supports(feature: HookFeature) = reviewed || feature in features
        var installed = false
        fun add(feature: HookFeature, ready: Boolean = true, action: () -> Unit): Boolean {
            if (!ready || !supports(feature)) return false
            val success = ModernHook.registerFeature(feature.name, action)
            if (success) installed = true
            return success
        }

        val needsSettings = supports(HookFeature.PREVIEW_FPS) || supports(HookFeature.LIGHT_PREVIEW) ||
            supports(HookFeature.ZOOM) || supports(HookFeature.FLASH_FOCUS) || supports(HookFeature.VIDEO)
        val needsLifecycle = needsSettings || supports(HookFeature.LENS_INDICATOR) || supports(HookFeature.MACRO)
        val camera = runCatching {
            DexSymbols.findClass("com.sec.android.app.camera.Camera", false, rt.loader)
        }.getOrNull()
        val lifecycle = needsLifecycle && camera != null &&
            ModernHook.registerFeature("lifecycle") { installLifecycle(camera) }
        val settings = lifecycle && needsSettings && ModernHook.registerFeature("settings") {
            settingsKey = DexSymbols.findClass("l9.f0", false, rt.loader)
            modeKey = Reflect.value(settingsKey, "MODE_CUSTOM_SETTING")
            cameraSettings = Reflect.field(requireNotNull(camera), "j")
            readMode = Reflect.method(DexSymbols.findClass("vc.j", false, rt.loader), "x", settingsKey)
        }
        val preview = lifecycle && (supports(HookFeature.LENS_INDICATOR) || supports(HookFeature.ZOOM) ||
            supports(HookFeature.FLASH_FOCUS) || supports(HookFeature.PREVIEW_FPS)) &&
            ModernHook.registerFeature("preview", ::installPreviewCallback)
        if (supports(HookFeature.PREVIEW_FPS) || supports(HookFeature.ZOOM)) {
            ModernHook.registerFeature("thermal", ::observeTemperature)
        }
        var publicSetting: Method? = null
        val shared = (supports(HookFeature.SKIP_TELE) || supports(HookFeature.PREVIEW_FPS) ||
            supports(HookFeature.FLASH_FOCUS) || supports(HookFeature.PANEL_LIGHT)) &&
            ModernHook.registerFeature("public setting") { publicSetting = installPublicSetting() }

        fpsInstalled = add(HookFeature.PREVIEW_FPS, shared && settings, ::installPreviewFps)
        add(HookFeature.LIGHT_PREVIEW, settings) { PhotoPreviewStream17(rt, this).install() }
        // 未導入・検証失敗時は純正の画質設定とモード一覧に触れない。
        if (shared && supports(HookFeature.SKIP_TELE) && CompanionStatus.isActive(SystemPropertyReader::get)) {
            val macroMode = MacroMode17(rt)
            val support = UltraTeleDeviceSupport.detect(rt.context)
            val sessionReady = add(HookFeature.SKIP_TELE, support.skipTele) {
                skipTele = SkipTele3x17(rt, macroMode::isActive).also { it.install() }
            }
            if (sessionReady && support.macro && supports(HookFeature.MACRO) && lifecycle) macroMode.install()
        }
        add(HookFeature.ZOOM, settings && preview) { PhotoZoomTiming17(rt, this).install() }
        add(HookFeature.VIDEO, settings) { VideoModes17(rt, this).install() }
        add(HookFeature.WIDE_LIGHT) { UltraWideLight17(rt).install() }
        add(HookFeature.FLASH_FOCUS, shared && preview && settings) {
            flashFocus = FlashFocus17(rt, this).also { it.install(requireNotNull(publicSetting)) }
        }
        add(HookFeature.LENS_INDICATOR, preview) {
            indicator = ActiveLensIndicator17(rt, this).also { it.install() }
        }
        add(HookFeature.PANEL_LIGHT, shared) {
            panelLight = CameraPanelLight17(rt).also { it.install() }
        }
        if (camera != null && reviewed) {
            if (ModernHook.registerFeature("pause audio") { CameraPauseAudio17(rt).install(camera) }) installed = true
        }
        if (camera != null && withResumeOptimization) {
            if (ModernHook.registerFeature("resume") { CameraResumeReceivers(rt).install(camera) }) installed = true
        }
        if (installed) rt.ready()
        return installed
    }

    private fun installLifecycle(camera: Class<*>) {
        fun rememberActivity(resuming: Boolean) = object : ModernHook.Callback() {
            override fun beforeHookedMethod(param: ModernHook.Param) {
                activity = WeakReference(param.thisObject as? Activity)
            }

            override fun afterHookedMethod(param: ModernHook.Param) {
                if (resuming && !param.hasThrowable()) activity.get()?.let { indicator?.onResume(it) }
            }
        }
        ModernHook.findAndHookMethod(camera, "onCreate", Bundle::class.java, rememberActivity(false))
        ModernHook.findAndHookMethod(camera, "onResume", rememberActivity(true))
        ModernHook.aroundMethod(requireNotNull(Reflect.method(camera, "onPause"))) { chain ->
            try {
                chain.proceed()
            } finally {
                stopZoomMeasurement()
                for (listener in pauseListeners) runCatching { listener.run() }
                    .onFailure { ModernHook.log("Camera pause listener: ${it.javaClass.simpleName}") }
            }
        }
        rt.onReloadReady { runCatching { !isPreviewing() }.getOrDefault(activity.get() == null) }
        rt.onRetire {
            previewListeners.clear()
            pauseListeners.clear()
        }
    }

    private fun observeTemperature() {
        val power = rt.context.getSystemService<PowerManager?>(PowerManager::class.java)
        thermalStatus = power?.getCurrentThermalStatus() ?: PowerManager.THERMAL_STATUS_SEVERE
        if (power != null) {
            val listener = OnThermalStatusChangedListener { thermalStatus = it }
            power.addThermalStatusListener(rt.context.getMainExecutor(), listener)
            rt.onRetire { power.removeThermalStatusListener(listener) }
        }
    }

    /** 個別設定の書き戻しを一度だけ仲介し、純正の処理が成功してから FPS を調整する。 */
    private fun installPublicSetting(): Method {
        val maker = DexSymbols.findClass("com.samsung.android.camera.core2.maker.MakerBase", false, rt.loader)
        val method = requireNotNull(Reflect.method(maker, "setPublicSetting", Key::class.java, Any::class.java))
        ModernHook.hookMethod(method, object : ModernHook.Callback() {
            override fun beforeHookedMethod(call: ModernHook.Param) {
                skipTele?.overrideSetting(call)
                flashFocus?.overrideSetting(call)
                panelLight?.overrideSetting(call)
            }

            override fun afterHookedMethod(call: ModernHook.Param) {
                if (fpsInstalled && !call.hasThrowable() && call.args[0] == CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE) {
                    applyPreviewFps(call.thisObject)
                }
            }
        })
        return method
    }

    private fun installPreviewFps() {
        val l = rt.loader
        val maker =
            DexSymbols.findClass("com.samsung.android.camera.core2.maker.MakerBase", false, l)
        ModernHook.findAndHookMethod(maker, "setSessionKeys", Map::class.java, object : ModernHook.Callback() {
            override fun afterHookedMethod(call: ModernHook.Param) {
                if (call.hasThrowable()) return
                val keys = call.args[0] as? Map<*, *> ?: return
                if (CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE in keys) applyPreviewFps(call.thisObject)
            }
        })
        // ヘルパーがインライン化される経路でもプレビュー用のビルダーだけを変更する。
        ModernHook.findAndHookMethod(
            maker,
            "applySettings",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    applyPreviewFps(call.thisObject)
                }
            },
        )
        val photoMaker =
            DexSymbols.findClass("com.samsung.android.camera.core2.maker.PhotoMakerBase", false, l)
        ModernHook.findAndHookMethod(
            photoMaker,
            "startPreviewRepeating",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    applyPreviewFps(call.thisObject)
                }
            },
        )
        // 初回接続時のインライン化を避けるため、最適化の解除は初期化処理に限る。
        ModernHook.deoptimize(
            Reflect.method(
                photoMaker,
                "connectCamDevice",
                DexSymbols.findClass("com.samsung.android.camera.core2.CamDevice", false, l),
                DexSymbols.findClass(
                    "com.samsung.android.camera.core2.container.DeviceConfiguration",
                    false,
                    l,
                ),
                DexSymbols.findClass(
                    "com.samsung.android.camera.core2.callback.MakerStateCallback",
                    false,
                    l,
                ),
                Handler::class.java,
            )!!,
        )
        ModernHook.findAndHookMethod(
            photoMaker,
            "createBuilderConfig",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    applyPreviewFps(call.thisObject)
                    if (rt.enabled(ConfigProvider.FPS) && mode() == 0)
                        ModernHook.log("Photo initial preview FPS prepared")
                }
            },
        )
    }

    private fun installPreviewCallback() {
        val l = rt.loader
        val callback =
            DexSymbols.findClass(
                CameraDexResolvers.resolvePreviewCallback()?.callbackClass
                    ?: "com.samsung.android.camera.core2.maker.PhotoMakerBase\$6",
                false,
                l,
            )
        val cap = DexSymbols.findClass("com.samsung.android.camera.core2.CamCapability", false, l)
        ModernHook.aroundMethod(
            Reflect.method(
                callback,
                "onPreviewCaptureResult",
                TotalCaptureResult::class.java,
                cap,
            )!!,
            ModernHook.Around { chain: Chain ->
                val value = chain.proceed()
                val result = chain.args[0] as? TotalCaptureResult
                if (result != null && rt.guard.allowed()) {
                    measure(result)
                    // 統計を読み出さないフレームでもレンズとピントの変化を通知する。
                    for (listener in previewListeners) listener.accept(chain.thisObject, result)
                }
                value
            },
        )
    }

    fun onPreviewResult(listener: BiConsumer<Any?, TotalCaptureResult>) {
        previewListeners.add(listener)
    }

    fun onPause(listener: Runnable) {
        pauseListeners.add(listener)
    }

    internal fun isPreviewing(): Boolean {
        val host = activity.get() ?: return false
        val engine = Reflect.get(host, "n") ?: return false
        return Reflect.get(engine, "B").toString() == "PREVIEWING"
    }

    fun thermalZoomLimited(): Boolean =
        thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
            PreviewPolicy.isCameraHeatLimited(sampledHeat) ||
            (rt.configured(ConfigProvider.FPS) && PreviewPolicy.isCameraHeatLimited(reportedHeat))

    fun rearCamera(): Boolean {
        val current = activity.get()
        if (current == null) return false
        try {
            val settings = cameraSettings!!.get(current)
            return settings != null && Reflect.call(settings, "f") as Int == 0
        } catch (error: ReflectiveOperationException) {
            return false
        }
    }

    fun mode(): Int {
        val a = activity.get()
        if (a == null || a.isFinishing() || readMode == null || cameraSettings == null) return Int.MIN_VALUE
        try {
            val settings = cameraSettings!!.get(a)
            return if (settings == null) Int.MIN_VALUE
            else readMode!!.invoke(settings, modeKey) as Int
        } catch (e: ReflectiveOperationException) {
            return Int.MIN_VALUE
        }
    }

    @Throws(ReflectiveOperationException::class)
    fun backVideoResolution(): Int {
        val a = activity.get()
        if (a == null) return Int.MIN_VALUE
        val settings = Reflect.get(a, "j")
        return Reflect.method(settings!!.javaClass, "d", settingsKey)!!.invoke(
            settings,
            Reflect.value(settingsKey, "BACK_CAMCORDER_RESOLUTION"),
        ) as Int
    }

    fun busy(): Boolean {
        try {
            val a = activity.get()
            val engine: Any? = if (a == null) null else Reflect.get(a, "n")
            return engine != null && "IDLE" != Reflect.get(engine, "C").toString()
        } catch (ignored: ReflectiveOperationException) {
            return true
        }
    }

    @Throws(ReflectiveOperationException::class)
    fun restoreNormalVideoSelection(resolution: Class<*>?) {
        if (!rt.available() || rt.configured(ConfigProvider.VIDEO) || !rt.guard.allowed()) return
        val a = activity.get()
        if (a == null) return
        val engine = Reflect.get(a, "n")
        if (engine == null || "IDLE" != Reflect.get(engine, "C").toString()) return
        val selected =
            Reflect.method(resolution!!, "j", Int::class.javaPrimitiveType)!!.invoke(
                null,
                backVideoResolution(),
            )
        val name = selected.toString()
        if (
            !java.util.Set.of<String?>("RESOLUTION_1920X1080_120FPS", "RESOLUTION_3840X2160_120FPS")
                .contains(name)
        )
            return
        val fallback = Reflect.value(resolution, name.replace("_120FPS", ""))
        val settings = Reflect.get(a, "j")
        rt.guard.arm()
        Reflect.method(settings!!.javaClass, "V", Int::class.javaPrimitiveType, settingsKey)!!
            .invoke(
                settings,
                Reflect.call(fallback!!, "e"),
                Reflect.value(settingsKey, "BACK_CAMCORDER_RESOLUTION"),
            )
        rt.report("VIDEO: disabled; restored native 30 fps selection")
    }

    // 起動時に純正と軽量プレビューの両方から参照するカメラ特性を共有する。
    internal fun cameraCharacteristics(id: String): CameraCharacteristics? {
        capabilities[id]?.let { return it }
        val manager = rt.context.getSystemService(CameraManager::class.java) ?: return null
        return capabilities.computeIfAbsent(id, manager::getCameraCharacteristics)
    }

    private fun applyPreviewFps(maker: Any?) {
        if (!rt.enabled(ConfigProvider.FPS) || mode() != 0) return
        try {
            val type: Int = Reflect.call(maker!!, "getMakerType") as Int
            val shooting: Int = Reflect.call(maker!!, "getMakerShootingMode") as Int
            if (type != 1 || (shooting != 1 && shooting != 2)) return
            val device = Reflect.get(maker!!, "mCamDevice")
            if (device == null) return
            val id = Reflect.call(device, "m") as? String ?: return
            val size: Size? = Reflect.get(maker!!, "mMainPreviewSurfaceSize") as Size?
            if (size == null) return
            val sizes =
                previewSupport.computeIfAbsent(id) { ignored: String? ->
                    ConcurrentHashMap<Size?, Boolean?>()
                }
            var supported = sizes!!.get(size)
            val characteristics = cameraCharacteristics(id) ?: return
            // 固定のストリーム性能だけをキャッシュし、温度制限は毎回確認する。
            if (supported == null) {
                val ranges =
                    characteristics.get<Array<Range<Int>?>?>(
                        CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
                    )
                val outputs =
                    characteristics.get<StreamConfigurationMap?>(
                        CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
                    )
                val minimum: Long =
                    if (outputs == null) 0
                    else
                        outputs.getOutputMinFrameDuration<SurfaceTexture?>(
                            SurfaceTexture::class.java,
                            size,
                        )
                supported =
                    PreviewPolicy.eligible(
                        true,
                        0,
                        type,
                        ranges != null &&
                            Arrays.asList<Range<Int>?>(*ranges).contains(CameraHooks17.PREVIEW_60),
                        minimum,
                        0,
                    )
                sizes!!.put(size, supported)
            }
            if (!supported) return
            var physicalFps = physicalFpsSupport.get(id)
            if (physicalFps == null) {
                val keys = characteristics.getAvailablePhysicalCameraRequestKeys()
                physicalFps =
                    keys != null && keys.contains(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
                physicalFpsSupport.put(id, physicalFps)
            }
            val builders = Reflect.get(maker, "mPreviewRequestBuilderMap") as? Map<*, *> ?: return
            val fpsKey = CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE
            var highRate = false
            var cameraHeat = 0
            var armed = false
            fun armForWrite() {
                if (!armed) {
                    rt.guard.arm()
                    armed = true
                }
            }

            for ((key, value) in builders) {
                val builder = value as? Builder ?: continue
                val heat = builder.get(CAMERA_HEAT) ?: 0
                cameraHeat = max(cameraHeat, heat)
                synchronized(builder) {
                    val saved = previewOverrides[builder]

                    if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ||
                        PreviewPolicy.isCameraHeatLimited(heat)
                    ) {
                        if (saved == null) continue
                        if (saved.ownsGlobal && builder.get(fpsKey) == PREVIEW_60) {
                            armForWrite()
                            builder.set(fpsKey, saved.global)
                        }
                        for ((physicalId, original) in saved.physical) {
                            if (builder.getPhysicalCameraKey(fpsKey, physicalId) == PREVIEW_60) {
                                armForWrite()
                                builder.setPhysicalCameraKey(fpsKey, original, physicalId)
                            }
                        }
                        previewOverrides.remove(builder)
                        continue
                    }

                    highRate = true
                    val global = builder.get(fpsKey)
                    if (global != PREVIEW_60) {
                        armForWrite()
                        val original = previewOverrides.getOrPut(builder) { SavedPreviewFps() }
                        builder.set(fpsKey, PREVIEW_60)
                        original.ownsGlobal = true
                        original.global = global
                    }
                    // 物理カメラだけ更新される場合もあるため、論理・物理の両方を確認し変更分だけ保存する。
                    val physicalIds = if (physicalFps) (key as? Pair<*, *>)?.second as? Set<*> else null
                    for (idValue in physicalIds.orEmpty()) {
                        val physicalId = idValue as? String ?: continue
                        val current = builder.getPhysicalCameraKey(fpsKey, physicalId)
                        if (current == PREVIEW_60) continue
                        armForWrite()
                        val original = previewOverrides.getOrPut(builder) { SavedPreviewFps() }
                        builder.setPhysicalCameraKey(fpsKey, PREVIEW_60, physicalId)
                        original.physical[physicalId] = current
                    }
                }
            }
            if (
                (id != reportedCameraId) ||
                    (size != reportedPreviewSize) ||
                    reportedHeat != cameraHeat ||
                    reportedHighRate != highRate
            ) {
                reportedCameraId = id
                reportedPreviewSize = size
                reportedHeat = cameraHeat
                reportedHighRate = highRate
                stream = "id=" + id + "; preview=" + size
                rt.report(
                    ((if (highRate) "PHOTO: requested 60 fps; "
                    else "PHOTO: native fps; thermal fallback; ") +
                        "cameraHeat=" +
                        cameraHeat +
                        "; " +
                        stream),
                )
            }
        } catch (unsupported: IllegalArgumentException) {
            // 無効なストリームは純正の設定を維持する。
            ModernHook.log(
                "Photo preview: retaining native stream: " + unsupported.javaClass.getSimpleName(),
            )
        } catch (error: ReflectiveOperationException) {
            rt.fail(error)
        } catch (error: CameraAccessException) {
            rt.fail(error)
        }
    }

    @Synchronized
    fun beginZoomMeasurement() {
        zoomUntil = SystemClock.uptimeMillis() + 1500
        zoomSlowIntervals = 0
        zoomTotalNanos = zoomSlowIntervals
        zoomIntervals = zoomTotalNanos
        zoomLastTimestamp = zoomIntervals
        zoomLastResult = null
    }

    @Synchronized
    private fun stopZoomMeasurement() {
        zoomUntil = 0
        zoomLastResult = null
    }

    @Synchronized
    private fun measureZoom(result: TotalCaptureResult, timestamp: Long, now: Long) {
        if (zoomUntil == 0L) return
        if (now >= zoomUntil) {
            val last = zoomLastResult
            val request = last?.request
            if (zoomIntervals > 0)
                ModernHook.log(
                    String.format(
                        Locale.ROOT,
                        "Photo zoom preview: %.1f fps; intervals=%d; over25ms=%d; requested=%s; result=%s;" +
                            " exposure=%s; cameraHeat=%s; zoomRatio=%s; runningPhysicalId=%s; active=%s",
                        zoomIntervals * 1000000000.0 / zoomTotalNanos,
                        zoomIntervals,
                        zoomSlowIntervals,
                        request?.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE),
                        last?.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE),
                        last?.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                        request?.get(CAMERA_HEAT),
                        runCatching { request?.get(SAMSUNG_ZOOM_RATIO) }.getOrNull()
                            ?: request?.get(CaptureRequest.CONTROL_ZOOM_RATIO),
                        last?.let(::runningPhysicalId),
                        last?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID),
                    ),
                )
            zoomUntil = 0
            zoomLastResult = null
            return
        }
        val interval: Long = timestamp - zoomLastTimestamp
        if (zoomLastTimestamp > 0 && interval > 0 && interval < 100000000L) {
            zoomIntervals++
            zoomTotalNanos += interval
            if (interval > 25000000L) zoomSlowIntervals++
        }
        zoomLastTimestamp = timestamp
        // 報告に使う最後の結果だけ、計測終了時にメタデータを読み出す。
        zoomLastResult = result
    }

    // 独自キーの型は端末依存なので、計測終了時に結果に含まれるキーをそのまま使う。
    private fun runningPhysicalId(result: TotalCaptureResult): String? =
        runCatching {
            val key = result.keys.firstOrNull { it.name.endsWith(".runningPhysicalId") } ?: return null
            formatRunningPhysicalId(result.get(key))
        }.getOrNull()

    private fun measure(result: TotalCaptureResult) {
        samples++
        previewFrameNumber = result.frameNumber
        val now = SystemClock.uptimeMillis()
        val readStatistics = now >= nextStatisticsRead
        if (readStatistics) {
            nextStatisticsRead = now + 200
            sampledHeat = result.request.get(CAMERA_HEAT) ?: 0
        }
        val zooming = zoomUntil != 0L
        if (!zooming && !readStatistics) return
        val timestamp = result.get<Long?>(CaptureResult.SENSOR_TIMESTAMP)
        if (timestamp == null) return
        if (zooming) measureZoom(result, timestamp, now)
        if (firstTimestamp == 0L || timestamp <= lastTimestamp) {
            firstTimestamp = timestamp
            firstFrame = result.getFrameNumber()
            samples = 0
        }
        lastTimestamp = timestamp
        val elapsed: Long = timestamp - firstTimestamp
        if (elapsed >= 5000000000L && samples > 1 && mode() == 0) {
            val fps: Double = (result.getFrameNumber() - firstFrame) * 1000000000.0 / elapsed
            val callbacks: Double = (samples - 1) * 1000000000.0 / elapsed
            val duration = result.get<Long?>(CaptureResult.SENSOR_FRAME_DURATION)
            val requested =
                result.getRequest().get<Range<Int>?>(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE)
            rt.report(
                String.format(
                    Locale.ROOT,
                    "PHOTO: %.1f fps; callbacks=%.1f; frameDuration=%s; request=%s; enabled=%s;" +
                        " cameraHeat=%s; %s",
                    fps,
                    callbacks,
                    duration,
                    requested,
                    rt.enabled(ConfigProvider.FPS),
                    result.getRequest().get<Int?>(CameraHooks17.CAMERA_HEAT),
                    stream,
                ),
            )
            firstTimestamp = timestamp
            firstFrame = result.getFrameNumber()
            samples = 1
        }
    }

    companion object {
        internal val SAMSUNG_ZOOM_RATIO =
            Key<Float?>("samsung.android.scaler.zoomRatio", CameraMetadataTypes.float)
        private val PREVIEW_60: Range<Int> = Range<Int>(60, 60)
        private val CAMERA_HEAT: Key<Int?> =
            Key<Int?>("samsung.android.control.overHeatHint", CameraMetadataTypes.integer)
    }
}

/** バイト列で返される物理カメラ ID は最初の NUL までを UTF-8 として表示する。 */
internal fun formatRunningPhysicalId(value: Any?): String? =
    when (value) {
        is ByteArray -> value.decodeToString().substringBefore('\u0000')
        is IntArray -> value.contentToString()
        else -> value?.toString()
    }
