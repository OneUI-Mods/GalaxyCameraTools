package net.ryuya_dev.galaxycamera

import android.animation.Animator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.os.Handler
import android.view.Choreographer
import android.view.Choreographer.FrameCallback
import android.view.View
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import io.github.libxposed.api.XposedInterface.Chain
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.concurrent.Executor
import java.util.function.Consumer
import kotlin.concurrent.Volatile
import kotlin.math.max
import org.json.JSONException

/** 写真と動画のライブ映像を表示に同期してズームし、未処理の要求は最新の倍率にまとめる。 */
class PhotoZoomTiming17(private val runtime: HostRuntime, private val camera: CameraHooks17) {
    private val selecting = ThreadLocal<Selection?>()
    private var nativeStep: Constructor<*>? = null
    private var settingKey: Class<*>? = null
    private var zoomKey: Any? = null
    @Volatile private var motion: Motion? = null
    private var nativeAnimator = WeakReference<ValueAnimator?>(null)

    @Throws(Exception::class)
    fun install() {
        runtime.onReloadReady { motion == null }
        camera.onPause {
            selecting.get()?.cancelled = true
            motion?.stop()
            nativeAnimator.get()?.cancel()
            nativeAnimator.clear()
        }
        val zoomView =
            DexSymbols.findClass(
                "com.sec.android.app.camera.layer.keyscreen.zoom.ZoomView",
                false,
                runtime.loader,
            )
        ModernHook.findAndHookMethod(
            zoomView,
            "initialize",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    try {
                        val source = Reflect.get(param.thisObject!!, "k")
                        val curves =
                            StockZoomCurves.encode(
                                (Reflect.get(source!!, "a") as MutableMap<*, *>?)!!
                            )
                        runtime.worker.post(
                            Runnable {
                                try {
                                    runtime.context
                                        .getContentResolver()
                                        .call(
                                            ConfigProvider.URI!!,
                                            "zoom_curves_publish",
                                            curves,
                                            null,
                                        )
                                } catch (error: RuntimeException) {
                                    ModernHook.log("Stock curve sharing unavailable")
                                }
                            }
                        )
                    } catch (error: ReflectiveOperationException) {
                        ModernHook.log("Stock curve sharing unavailable")
                    } catch (error: JSONException) {
                        ModernHook.log("Stock curve sharing unavailable")
                    }
                }
            },
        )
        val stepType = DexSymbols.findClass("v9.m", false, runtime.loader)
        nativeStep =
            stepType.getDeclaredConstructor(
                zoomView,
                Long::class.javaPrimitiveType,
                ArrayList::class.java,
                Int::class.javaPrimitiveType,
            )
        nativeStep!!.setAccessible(true)
        settingKey = DexSymbols.findClass("l9.f0", false, runtime.loader)
        zoomKey = Reflect.value(settingKey, "ZOOM_VALUE")
        ModernHook.hookAllConstructors(
            stepType,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(param: ModernHook.Param) {
                    val selection = selecting.get()
                    if (
                        selection != null &&
                            param.args[0] === selection.view &&
                            param.args[3] as Int == 1
                    ) {
                        selection.runner = param.thisObject as Runnable?
                        selection.generation = param.args[1] as Long
                        selection.points = param.args[2] as ArrayList<*>?
                    }
                }
            },
        )
        // スーパー手ブレ補正時の上書きは H2 の実行中に限定し、機能判定やタッチ判定には影響させない。
        ModernHook.findAndHookMethod(
            zoomView,
            "x2",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val active = selecting.get()
                    if (active != null && active.view === param.thisObject && active.steady)
                        param.setResult(true)
                }
            },
        )
        val nativeListener = DexSymbols.findClass("v9.p", false, runtime.loader)
        ModernHook.findAndHookMethod(
            nativeListener,
            "onAnimationStart",
            Animator::class.java,
            object : ModernHook.Callback() {
                @Throws(Exception::class)
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    val active = selecting.get() ?: return
                    val listener = param.thisObject ?: return
                    if (Reflect.get(listener, "b") !== active.view || Reflect.get(listener, "a") != 0) return
                    val animator = param.args[0] as? ValueAnimator ?: return
                    animator.duration = LensMotionTiming.duration(animator.duration.toInt()).toLong()
                    animator.interpolator = TimeInterpolator { LensMotionTiming.phase(it) }
                    nativeAnimator = WeakReference(animator)
                    ModernHook.log(
                        "Lens motion: native animator; mode=${active.mode}; steady=${active.steady}; " +
                            "duration=${animator.duration}"
                    )
                }
            },
        )
        val selectLens =
            Reflect.method(zoomView, "H2", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)!!
        ModernHook.deoptimize(selectLens)
        ModernHook.aroundMethod(
            selectLens,
            ModernHook.Around { chain: Chain ->
                val mode = camera.mode()
                val view = chain.thisObject as View
                val previousZoom = motion?.let { active ->
                    val zoom = active.cancelForReplacement()
                    zoom.takeIf { active.selection.view === view && active.selection.mode == mode }
                }
                if (!runtime.enabled(ConfigProvider.LENS_MOTION) || (mode != 0 && mode != 1))
                    return@Around chain.proceed()
                val steady = mode == 1 && "SUPER_STEADY" == Reflect.get(view, "f").toString()
                val selection = Selection(view, mode, steady)
                selecting.set(selection)
                val result = try {
                    camera.beginZoomMeasurement()
                    chain.proceed()
                } finally {
                    selecting.remove()
                }
                // カーブがない遷移は純正の ValueAnimator が処理する。
                val runner = selection.runner
                if (runner == null || selection.cancelled) return@Around result
                try {
                    val next = Motion(selection, previousZoom)
                    runtime.guard.arm()
                    selection.generation++
                    next.generationField.setInt(view, selection.generation.toInt())
                    next.nativeHandler.removeCallbacks(runner)
                    motion = next
                    try {
                        next.start()
                    } catch (error: Throwable) {
                        next.returnToNative()
                        runtime.fail(error)
                    }
                } catch (error: ReflectiveOperationException) {
                    ModernHook.log("Photo zoom: retaining native timing: " + error)
                } catch (error: IllegalArgumentException) {
                    ModernHook.log("Photo zoom: retaining native timing: " + error)
                }
                result
            },
        )
        ModernHook.findAndHookMethod(
            zoomView,
            "clear",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(param: ModernHook.Param) {
                    selecting.get()?.takeIf { it.view === param.thisObject }?.cancelled = true
                    motion?.takeIf { it.selection.view === param.thisObject }?.stop()
                }
            },
        )
        runtime.onChanged(
            Runnable {
                if (!runtime.enabled(ConfigProvider.LENS_MOTION)) {
                    motion?.returnToNative()
                    val current = nativeAnimator.get()
                    if (current != null && current.isRunning()) current.end()
                }
            }
        )
    }

    private class Selection(val view: View, val mode: Int, val steady: Boolean) {
        var runner: Runnable? = null
        var points: ArrayList<*>? = null
        var generation = 0L
        var cancelled = false
    }

    private inner class Motion(val selection: Selection, previousZoom: Float?) : FrameCallback {
        private val choreographer = Choreographer.getInstance()
        private val curve: ZoomCurve.TimingCurve
        private val settings: Any
        val nativeHandler: Handler
        val generationField: Field
        private val runningField: Field
        private val fromZoom: Float
        private val toZoom: Float
        private val target: Int
        private var currentZoom: Float
        private val duration: Int
        private val writeZoom: Method
        private val updateButtons: Method
        private val updateLabel: Method
        private val completion: Runnable
        private val requests: ZoomRequestQueue
        private var started = 0L
        private var frames = 0
        @Volatile private var stopped = false
        @Volatile private var cameraWrites = 0
        private var thermalPaced = false
        private val writePacer = ZoomWritePacer()

        init {
            val nativePoints = requireNotNull(selection.points)
            require(nativePoints.size in 2..1000)
            val points = nativePoints.map { point ->
                requireNotNull(point)
                ZoomCurve.Point(
                    requireNotNull(Reflect.get(point, "a") as? Float),
                    requireNotNull(Reflect.get(point, "b") as? Int),
                )
            }
            curve = requireNotNull(ZoomCurve.normalizeForTiming(points)) { "Unknown curve duration" }
            // 純正カーブの中間点と待ち時間は、純正処理に戻す場合だけ使う。
            toZoom = curve.points.last().zoom
            fromZoom = LensMotionTiming.startZoom(curve.points.first().zoom, toZoom, previousZoom)
            currentZoom = fromZoom
            target = Math.round(toZoom * 1000f)
            duration = LensMotionTiming.durationForZoom(fromZoom, toZoom)
            val view = selection.view
            val presenter = requireNotNull(Reflect.get(view, "b"))
            settings = requireNotNull(Reflect.get(presenter, "d"))
            nativeHandler = requireNotNull(Reflect.get(view, "I") as? Handler)
            val completionHandler = requireNotNull(Reflect.get(view, "L") as? Handler)
            completion = requireNotNull(Reflect.get(view, "S") as? Runnable)
            generationField = Reflect.field(view.javaClass, "l")!!
            runningField = Reflect.field(view.javaClass, "p")!!
            writeZoom = Reflect.method(settings.javaClass, "V", Int::class.javaPrimitiveType, settingKey)!!
            updateButtons = Reflect.method(view.javaClass, "C2", Int::class.javaPrimitiveType)!!
            updateLabel = Reflect.method(view.javaClass, "N2", Int::class.javaPrimitiveType)!!
            requests =
                ZoomRequestQueue(
                    Executor { nativeHandler.post(it) },
                    ZoomRequestQueue.Writer { value: Int ->
                        if (!stopped) {
                            writeZoom.invoke(settings, value, zoomKey)
                            cameraWrites++
                        }
                    },
                    // 最終倍率が書き込まれてから、純正のハンドラーで世代を確認して完了する。
                    Runnable { completionHandler.post { complete() } },
                    Consumer { error: Exception? ->
                        runtime.main.post(
                            Runnable {
                                if (stopped) return@Runnable
                                returnToNative()
                                runtime.fail(error!!)
                            }
                        )
                    },
                )
        }

        private fun isCurrentGeneration(): Boolean =
            selection.view.isAttachedToWindow &&
                generationField.getInt(selection.view).toLong() == selection.generation &&
                runningField.getBoolean(selection.view)

        private fun canContinue(): Boolean {
            if (stopped) return false
            if (!isCurrentGeneration()) {
                stop()
                return false
            }
            if (!runtime.enabled(ConfigProvider.LENS_MOTION) || camera.mode() != selection.mode) {
                returnToNative()
                return false
            }
            return true
        }

        private fun updateUi(value: Int) {
            updateButtons.invoke(selection.view, value)
            updateLabel.invoke(selection.view, value)
        }

        fun start() {
            started = System.nanoTime()
            choreographer.postFrameCallback(this)
            ModernHook.log(
                "Lens motion: live zoom; mode=${selection.mode}; steady=${selection.steady}; " +
                    "duration=$duration; startNanos=$started"
            )
        }

        override fun doFrame(frameTimeNanos: Long) {
            try {
                if (!canContinue()) return
                val progress = ((frameTimeNanos - started) / (duration * 1_000_000f)).coerceIn(0f, 1f)
                currentZoom = LensMotionTiming.zoomAt(fromZoom, toZoom, progress)
                val finished = progress >= 1f
                val value = if (finished) target else Math.round(currentZoom * 1000f)
                updateUi(value)
                frames++

                // プレビューのフレーム番号は写真モードでのみ取得できる。
                val thermal = selection.mode == 0 && camera.thermalZoomLimited()
                thermalPaced = thermalPaced || thermal
                if (writePacer.accept(value, frameTimeNanos, finished, thermal, camera.previewFrameNumber)) {
                    requests.submit(value, finished)
                }
                if (!finished && !stopped) choreographer.postFrameCallback(this)
            } catch (error: Throwable) {
                returnToNative()
                runtime.fail(error)
            }
        }

        private fun complete() {
            if (stopped) return
            try {
                if (!isCurrentGeneration()) {
                    stop()
                    return
                }
                stop()
                completion.run()
                ModernHook.log(
                    "Lens motion: completed; display samples=$frames; camera writes=$cameraWrites; " +
                        "thermal pacing=$thermalPaced; target=$target"
                )
            } catch (error: ReflectiveOperationException) {
                returnToNative()
                runtime.fail(error)
            }
        }

        fun returnToNative() {
            if (stopped) return
            stop()
            try {
                if (!isCurrentGeneration()) return
                val elapsed: Int =
                    if (started == 0L) 0
                    else (max(0L, System.nanoTime() - started) / 1_000_000L).toInt()
                val index =
                    curve.nextNativeIndex(
                        LensMotionTiming.curveTime(elapsed, duration, curve.durationMillis),
                    )
                val continuation =
                    nativeStep!!.newInstance(
                        selection.view,
                        selection.generation,
                        selection.points,
                        index,
                    ) as Runnable
                nativeHandler.post(continuation)
            } catch (error: Throwable) {
                runtime.fail(error)
            }
        }

        fun cancelForReplacement(): Float {
            // 旧操作の未送信要求と完了通知を破棄し、丸める前の倍率を次の操作に渡す。
            stop()
            return currentZoom
        }

        fun stop() {
            if (stopped) return
            stopped = true
            requests.cancel()
            choreographer.removeFrameCallback(this)
            if (motion == this) motion = null
        }
    }
}

/** 表示は毎フレーム更新し、カメラへの書き込みだけを間引く。 */
internal class ZoomWritePacer {
    private val thermalPacer = ThermalZoomPacer()
    private var lastTarget = Int.MIN_VALUE
    private var lastWriteNanos = Long.MIN_VALUE

    fun accept(
        value: Int,
        nowNanos: Long,
        finished: Boolean,
        thermal: Boolean,
        previewFrame: Long,
    ): Boolean {
        if (!finished) {
            // 120 Hz の 2 周期より短くし、時刻の揺れで 3 周期待つことを防ぐ。
            if (value == lastTarget) return false
            if (lastWriteNanos != Long.MIN_VALUE && nowNanos - lastWriteNanos < 14_000_000L)
                return false
            if (thermal && !thermalPacer.accept(previewFrame, nowNanos, false)) return false
        }
        lastTarget = value
        lastWriteNanos = nowNanos
        return true
    }
}
