package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureRequest.Builder
import android.hardware.camera2.CaptureRequest.Key
import net.ryuya_dev.galaxycamera.CameraHooks17.Companion.SAMSUNG_ZOOM_RATIO
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.Optional
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/** 3倍望遠に切り替わる範囲だけ、写真・動画の自動レンズ切り替えを止める。 */
internal class SkipTele3x17(private val rt: HostRuntime, private val camera: CameraHooks17) {
    private val bands = ConcurrentHashMap<String, Optional<Tele3xSkipPolicy.TeleBand>>()
    private val overrides = Tele3xOverrides()
    private val applying = ThreadLocal<Boolean>()
    private lateinit var device: Field
    private lateinit var cameraId: Method
    private lateinit var previewBuilders: Field
    private lateinit var setPublicSetting: Method

    fun install() {
        if (!UltraTeleDeviceSupport.isSupported(rt.context)) return
        val loader = rt.loader
        val makerBase =
            DexSymbols.findClass("com.samsung.android.camera.core2.maker.MakerBase", false, loader)
        val photoMaker =
            DexSymbols.findClass("com.samsung.android.camera.core2.maker.PhotoMakerBase", false, loader)
        val camDevice = DexSymbols.findClass("com.samsung.android.camera.core2.CamDevice", false, loader)
        device = requireNotNull(Reflect.field(makerBase, "mCamDevice"))
        cameraId = requireNotNull(Reflect.method(camDevice, "m"))
        previewBuilders = requireNotNull(Reflect.field(makerBase, "mPreviewRequestBuilderMap"))
        setPublicSetting = requireNotNull(
            Reflect.method(makerBase, "setPublicSetting", Key::class.java, Any::class.java),
        )

        ModernHook.hookMethod(
            setPublicSetting,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (applying.get() == true || param.hasThrowable()) return
                    val maker = param.thisObject ?: return
                    when (param.args[0]) {
                        DUAL_CAMERA_DISABLE -> overrides.onNativeSetting(maker, param.args[1] as? Boolean)
                        SAMSUNG_ZOOM_RATIO, CaptureRequest.CONTROL_ZOOM_RATIO -> Unit
                        else -> return
                    }
                    update(maker)
                }
            },
        )
        ModernHook.findAndHookMethod(
            makerBase,
            "setSessionKeys",
            Map::class.java,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    if (applying.get() == true || param.hasThrowable()) return
                    val maker = param.thisObject ?: return
                    val keys = param.args[0] as? Map<*, *>
                    if (keys != null && keys.containsKey(DUAL_CAMERA_DISABLE)) {
                        overrides.onNativeSetting(maker, keys[DUAL_CAMERA_DISABLE] as? Boolean)
                    }
                    update(maker)
                }
            },
        )
        val beforeRequest = object : ModernHook.Callback() {
            override fun beforeHookedMethod(param: ModernHook.Param) {
                if (applying.get() == true) return
                update(param.thisObject ?: return)
            }
        }
        ModernHook.findAndHookMethod(makerBase, "applySettings", beforeRequest)
        ModernHook.findAndHookMethod(photoMaker, "startPreviewRepeating", beforeRequest)
        // 動画の親クラスはプロファイル外。基底メソッドの解決済みの名前で独自の宣言だけを探す。
        runCatching {
            val videoBase =
                DexSymbols.findClass("com.samsung.android.camera.core2.maker.VideoMaker", false, loader)
                    .superclass ?: return@runCatching
            if (videoBase == makerBase || videoBase == photoMaker || !makerBase.isAssignableFrom(videoBase)) {
                return@runCatching
            }
            val start = Reflect.method(makerBase, "startPreviewRepeating") ?: return@runCatching
            ModernHook.hookMethod(DexSymbols.declaredMethod(videoBase, start.name), beforeRequest)
        }
    }

    private fun update(maker: Any) {
        val enabled = rt.enabled(ConfigProvider.SKIP_TELE_3X)
        if (!enabled && !overrides.owns(maker)) return
        val id = runCatching {
            val camDevice = device.get(maker) ?: return
            cameraId.invoke(camDevice) as? String
        }.getOrNull() ?: return
        val band = bandFor(id) ?: return
        val builders = (previewBuilders.get(maker) as? Map<*, *>)?.values ?: return
        val zoom = readZoom(builders, SAMSUNG_ZOOM_RATIO)
            ?: readZoom(builders, CaptureRequest.CONTROL_ZOOM_RATIO)
            ?: Float.NaN
        val wantDisable = Tele3xSkipPolicy.shouldDisableDualCamera(enabled, zoom, band)
        // 復元には保存した値を使うため、現在値を読み出せなくても一括設定を試せる。
        val current = if (wantDisable) {
            val builder = builders.firstNotNullOfOrNull { it as? Builder } ?: return
            runCatching { builder.get(DUAL_CAMERA_DISABLE) }.getOrElse { return }
        } else {
            if (!overrides.owns(maker)) return
            null
        }
        val changed = overrides.update(maker, current, wantDisable) { value ->
            write(maker, builders, value)
        }
        if (changed) {
            ModernHook.log("Skip tele 3x: camera=$id; zoom=$zoom; disable=$wantDisable; band=$band")
        }
    }

    private fun bandFor(id: String): Tele3xSkipPolicy.TeleBand? {
        bands[id]?.let { return it.orElse(null) }
        return runCatching {
            bands.computeIfAbsent(id) {
                Optional.ofNullable(UltraTeleDeviceSupport.resolveTeleBand(it, camera::cameraCharacteristics))
            }.orElse(null)
        }.getOrNull()
    }

    private fun readZoom(builders: Collection<*>, key: Key<out Float?>): Float? =
        builders.firstNotNullOfOrNull {
            val builder = it as? Builder ?: return@firstNotNullOfOrNull null
            runCatching { builder.get(key) }.getOrNull()
        }

    private fun write(maker: Any, builders: Collection<*>, value: Boolean?): Tele3xOverrides.WriteResult {
        if (!rt.guard.allowed()) return Tele3xOverrides.WriteResult.FAILED
        rt.guard.arm()
        applying.set(true)
        try {
            // 純正の経路でプレビュー・静止画・録画の全ビルダーをまとめて更新する。
            setPublicSetting.invoke(maker, DUAL_CAMERA_DISABLE, value)
            return Tele3xOverrides.WriteResult.ALL
        } catch (_: Exception) {
            // 接続途中は準備済みのプレビューだけに反映し、接続後に一括設定を再試行する。
            var written = false
            for (builder in builders) {
                if (builder !is Builder) continue
                if (runCatching { builder.set(DUAL_CAMERA_DISABLE, value) }.isSuccess) written = true
            }
            return if (written) Tele3xOverrides.WriteResult.PREVIEW_ONLY else Tele3xOverrides.WriteResult.FAILED
        } finally {
            applying.remove()
        }
    }

    private companion object {
        val DUAL_CAMERA_DISABLE =
            Key<Boolean?>("samsung.android.control.dualCameraDisable", CameraMetadataTypes.boolean)
    }
}

/** 純正の未設定値と、モジュールがまだ変更していない状態を区別して保持する。 */
internal class Tele3xOverrides {
    enum class WriteResult { ALL, PREVIEW_ONLY, FAILED }

    private class SavedOverride(var original: Boolean?, var previewOnly: Boolean = false)
    private val savedOriginal = Collections.synchronizedMap(WeakHashMap<Any, SavedOverride>())

    fun owns(maker: Any): Boolean = savedOriginal.containsKey(maker)

    fun onNativeSetting(maker: Any, value: Boolean?) {
        synchronized(maker) {
            // 録画などで純正側が自ら切り替えを止めたら、以後は解除しない。
            if (value == true) savedOriginal.remove(maker)
            else savedOriginal[maker]?.original = value
        }
    }

    /** 実際に上書きの開始・終了が起きた場合だけログ出力を許可する。 */
    fun update(maker: Any, current: Boolean?, wantDisable: Boolean, write: (Boolean?) -> WriteResult): Boolean =
        synchronized(maker) {
            val saved = savedOriginal[maker]
            if (!wantDisable) {
                if (saved == null || write(saved.original) == WriteResult.FAILED) return false
                savedOriginal.remove(maker)
                return true
            }
            // 接続後の再試行では、プレビューに書いた true を純正値として保存しない。
            val entry = if (current == true) {
                saved?.takeIf { it.previewOnly } ?: return false
            } else {
                SavedOverride(current)
            }
            val result = write(true)
            if (result == WriteResult.FAILED) return false
            entry.previewOnly = result == WriteResult.PREVIEW_ONLY
            savedOriginal[maker] = entry
            saved == null
        }
}
