package net.ryuya_dev.galaxycamera

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import net.ryuya_dev.galaxycamera.compat.CameraDexResolvers
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Supplier
import kotlin.jvm.JvmField
import kotlin.math.log

/** Expert RAW 標準のスナップショット、ぼかし、プレビュー開始通知を利用する。 */
class ExpertRawHooks17(runtime: HostRuntime) {
    private val rt: HostRuntime
    private val original: ThreadLocal<Boolean?>? =
        ThreadLocal.withInitial<Boolean?>(Supplier { false })
    private var pending: ExpertRawHooks17.Pending? = null
    private var motion: RawLensMotion17? = null
    private var queuedLens: Int? = null
    private var postedSwitch: Runnable? = null
    private var animationType: Class<*>? = null
    private var callbackType: Class<*>? = null
    private var engineState: Class<*>? = null
    private var previewChange: Any? = null
    private var previewing: Any? = null
    private var switchCamera: Method? = null
    private var request: Method? = null

    init {
        rt = runtime
    }

    @Throws(Exception::class)
    fun install() {
        val l = rt.loader
        val engine = DexSymbols.findClass(ExpertRawHooks17.BASE + "engine.CommonEngine", false, l)
        val animation =
            DexSymbols.findClass(
                ExpertRawHooks17.BASE + "layer.previewanimation.PreviewAnimationLayerView",
                false,
                l,
            )
        animationType =
            DexSymbols.findClass(
                ExpertRawHooks17.BASE +
                    "interfaces.PreviewAnimationLayerManager\$PreviewAnimationType",
                false,
                l,
            )
        callbackType =
            DexSymbols.findClass(
                ExpertRawHooks17.BASE +
                    "interfaces.PreviewAnimationLayerManager\$PreviewSnapshotEventListener",
                false,
                l,
            )
        engineState =
            DexSymbols.findClass(ExpertRawHooks17.BASE + "interfaces.Engine\$State", false, l)
        previewChange = Reflect.value(animationType, "PREVIEW_CHANGE")
        previewing = Reflect.value(engineState, "PREVIEWING")
        request =
            Reflect.method(
                animation,
                "requestPreviewAnimation",
                animationType,
                callbackType,
                Rect::class.java,
            )
        switchCamera = Reflect.method(engine, "switchCamera", Int::class.javaPrimitiveType)
        val presenter =
            DexSymbols.findClass(
                ExpertRawHooks17.BASE + "shootingmode.abstraction.AbstractShootingModePresenter",
                false,
                l,
            )
        ModernHook.findAndHookMethod(
            presenter,
            "switchCamera",
            Int::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (
                        !rt.enabled(ConfigProvider.ANIMATION) ||
                            Looper.myLooper() != Looper.getMainLooper()
                    )
                        return
                    try {
                        ModernHook.log("Expert RAW presenter lens request=" + p.args[0])
                        val source = Reflect.get(p.thisObject!!, "mEngine")
                        if (prepare(source!!, p.args[0] as Int)) {
                            Reflect.call(Reflect.call(source!!, "getAeAfManager")!!, "resetAeAfAwb")
                            p.setResult(null)
                        }
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        ModernHook.deoptimize(
            Reflect.method(
                DexSymbols.findClass(
                    ExpertRawHooks17.BASE + "shootingmode.pro.ProPresenter",
                    false,
                    l,
                ),
                "handleLensTypeChanged",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )!!
        )
        val dex = CameraDexResolvers.resolveExpertRawPro()
        val pro =
            DexSymbols.findClass(ExpertRawHooks17.BASE + "shootingmode.pro.ProPresenter", false, l)
        val settingKey =
            DexSymbols.findClass(ExpertRawHooks17.BASE + "interfaces.CameraSettings\$Key", false, l)
        for (caller in
            arrayOf<Method?>(
                Reflect.method(
                    pro,
                    dex?.settingConsumerLambda ?: "lambda\$initializeSettingChangeConsumerMap\$53",
                    settingKey,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                ),
                Reflect.method(
                    pro,
                    "onCameraSettingChanged",
                    settingKey,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                ),
                Reflect.method(
                    DexSymbols.findClass(
                        dex?.proSettingListenerClass ?: (ExpertRawHooks17.BASE + "shootingmode.pro.j"),
                        false,
                        l,
                    ),
                    "onCameraSettingChanged",
                    settingKey,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                ),
                Reflect.method(presenter, "switchCamera", Int::class.javaPrimitiveType),
            )) {
            ModernHook.deoptimize(caller!!)
        }
        ModernHook.hookMethod(
            switchCamera!!,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (
                        original!!.get()!! ||
                            Looper.myLooper() != Looper.getMainLooper() ||
                            !rt.enabled(ConfigProvider.ANIMATION)
                    )
                        return
                    try {
                        rt.report("EXPERT RAW: lens request " + p.args[0])
                        if (prepare(p.thisObject!!, p.args[0] as Int)) p.setResult(null)
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            animation,
            "onPreviewSnapShotError",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (pending != null && pending!!.layer === p.thisObject) pending!!.finish(false)
                }
            },
        )
        ModernHook.findAndHookMethod(
            animation,
            "startPreviewChangeAnimation",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (motion != null && motion!!.owns(p.thisObject)) p.setResult(null)
                }
            },
        )
        ModernHook.findAndHookMethod(
            animation,
            "hidePreviewAnimation",
            Rect::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (motion != null && motion!!.owns(p.thisObject)) {
                        motion!!.onPreviewReady()
                        p.setResult(null)
                    }
                }
            },
        )
        val raw = DexSymbols.findClass(ExpertRawHooks17.BASE + "GalaxyRaw", false, l)
        ModernHook.findAndHookMethod(
            raw,
            "onPause",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    cancelTransitions()
                }
            },
        )
        rt.onChanged(
            Runnable {
                if (!rt.enabled(ConfigProvider.ANIMATION)) {
                    cancelQueuedSwitch()
                    if (pending != null) pending!!.finish(false)
                    if (motion != null) motion!!.finish()
                }
            }
        )
        rt.onRetire(::cancelTransitions)
        rt.onReloadReady { pending == null && motion == null && queuedLens == null }
        rt.ready()
    }

    private fun cancelQueuedSwitch() {
        queuedLens = null
        postedSwitch?.let(rt.main::removeCallbacks)
        postedSwitch = null
    }

    private fun cancelTransitions() {
        cancelQueuedSwitch()
        pending?.cancel()
        motion?.finish()
    }

    private fun canSwitch(context: Any): Boolean {
        if (rt.isRetired || Reflect.call(context, "isRunning") != true ||
            Reflect.call(context, "isCapturing") != false
        ) return false
        val activity = Reflect.call(context, "getActivity") as? Activity ?: return false
        return !activity.isFinishing && !activity.isDestroyed
    }

    private fun postSwitch(engine: Any, context: Any, lens: Int) {
        cancelQueuedSwitch()
        val task = object : Runnable {
            override fun run() {
                if (postedSwitch !== this) return
                postedSwitch = null
                if (!rt.enabled(ConfigProvider.ANIMATION)) return
                try {
                    if (Reflect.get(engine, "mCameraContext") !== context || !canSwitch(context)) return
                    if (!prepare(engine, lens) && canSwitch(context)) switchCamera!!.invoke(engine, lens)
                } catch (error: Throwable) {
                    rt.fail(error)
                }
            }
        }
        postedSwitch = task
        if (!rt.main.post(task)) postedSwitch = null
    }

    @Throws(Exception::class)
    private fun prepare(engine: Any, cameraId: Int): Boolean {
        if (postedSwitch != null) cancelQueuedSwitch()
        if (motion != null) {
            queuedLens = cameraId
            return true
        }
        // 前後カメラや画面比率、解像度の切り替えには純正のコールバックを残す。
        if (pending != null) {
            if (pending!!.engine === engine) {
                pending!!.cameraId = cameraId
                return true
            }
            pending!!.cancel()
        }
        val context = Reflect.get(engine, "mCameraContext") ?: return false
        if (!canSwitch(context)) return false
        if (
            !(Reflect.method(engine.javaClass, "isCurrentState", engineState)!!.invoke(
                engine,
                previewing,
            ) as Boolean)
        )
            return false
        val layer =
            Reflect.call(
                Reflect.call(context!!, "getLayerManager")!!,
                "getPreviewAnimationLayerManager",
            )
        val currentAnimation = Reflect.call(layer!!, "getCurrentAnimationType").toString()
        val adoptSnapshot: Boolean =
            "PREVIEW_CHANGE" == currentAnimation &&
                Reflect.get(layer!!, "mPreviewEventListener") == null
        if ("NONE" != currentAnimation && !adoptSnapshot) return false
        val settings = Reflect.call(context!!, "getCameraSettings")
        if (Reflect.call(settings!!, "getCameraId") as Int == cameraId) {
            rt.report("EXPERT RAW: settings already reference requested lens")
            ModernHook.log("Expert RAW requested lens already selected: " + cameraId)
            return false
        }
        val rect: Rect? =
            Reflect.call(Reflect.call(context!!, "getPreviewManager")!!, "getPreviewLayoutRect")
                as Rect?
        if (rect == null || rect.isEmpty()) return false
        rt.guard.arm()
        val oldCameraId: Int = Reflect.call(settings!!, "getCameraId") as Int
        val next = Pending(engine, cameraId, context, layer, oldCameraId)
        pending = next
        val callback =
            SnapshotCallback.create(rt.loader, callbackType!!, Runnable { next.finish(true) })
        try {
            rt.main.postDelayed(next.timeout, 600)
            if (adoptSnapshot) {
                Reflect.field(layer!!.javaClass, "mPreviewEventListener")!!.set(layer, callback)
                if (Reflect.get(layer!!, "mSnapShotTaken") as Boolean)
                    rt.main.post(Runnable { next.finish(true) })
                ModernHook.log("Expert RAW: adopted native lens snapshot")
            } else {
                request!!.invoke(layer, previewChange, callback, Rect(rect))
            }
            rt.report("EXPERT RAW: waiting for preview snapshot")
            return true
        } catch (error: Throwable) {
            next.cancel()
            throw error
        }
    }

    private inner class Pending(e: Any, id: Int, c: Any, view: Any, oldId: Int) {
        @JvmField val engine: Any
        @JvmField val context: Any
        @JvmField val layer: Any
        @JvmField val oldCameraId: Int
        @JvmField var cameraId: Int
        @JvmField val done: AtomicBoolean = AtomicBoolean()
        @JvmField val timeout: Runnable = Runnable { finish(false) }

        init {
            oldCameraId = oldId
            engine = e
            cameraId = id
            context = c
            layer = view
        }

        fun cancel() {
            if (!done.compareAndSet(false, true)) return
            rt.main.removeCallbacks(timeout)
            if (pending == this) pending = null
            try {
                Reflect.call(layer, "cancelAllAnimator")
                Reflect.call(layer, "cancelPreviewAnimation")
            } catch (ignored: ReflectiveOperationException) {}
        }

        fun finish(snapshot: Boolean) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                rt.main.post(Runnable { finish(snapshot) })
                return
            }
            // 複製待ちに元のレンズへ戻った場合は、新しいプレビューの通知が来ない。
            if (cameraId == oldCameraId) {
                cancel()
                return
            }
            if (!done.compareAndSet(false, true)) return
            rt.main.removeCallbacks(timeout)
            if (pending == this) pending = null
            try {
                if (!snapshot) {
                    Reflect.call(layer, "cancelAllAnimator")
                    Reflect.call(layer, "cancelPreviewAnimation")
                }
                if (!canSwitch(context)) return
                if (snapshot && rt.enabled(ConfigProvider.ANIMATION)) {
                    try {
                        motion =
                            RawLensMotion17(
                                rt,
                                context,
                                layer,
                                oldCameraId,
                                cameraId,
                                Runnable {
                                    motion = null
                                    val nextLens: Int? = queuedLens
                                    queuedLens = null
                                    if (nextLens != null && rt.enabled(ConfigProvider.ANIMATION)) {
                                        postSwitch(engine, context, nextLens)
                                    }
                                },
                            )
                        motion!!.start()
                    } catch (unsupported: Exception) {
                        motion = null
                        ModernHook.log(
                            "Expert RAW lens geometry unavailable; retaining native blur: " +
                                unsupported
                        )
                    }
                }
                original!!.set(true)
                try {
                    switchCamera!!.invoke(engine, cameraId)
                } finally {
                    original!!.remove()
                }
                rt.report(
                    if (snapshot) "EXPERT RAW: native preview transition"
                    else "EXPERT RAW: snapshot unavailable; native lens switch"
                )
            } catch (e: Throwable) {
                if (motion != null) motion!!.finish()
                rt.fail(e)
            }
        }
    }

    companion object {
        private const val BASE: String = "com.samsung.android.app.galaxyraw."
    }
}
