package net.ryuya_dev.galaxycamera

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.SizeF
import android.view.SurfaceView
import android.view.View
import android.view.animation.LinearInterpolator
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import kotlin.jvm.JvmStatic
import kotlin.math.abs
import kotlin.math.min

/** レンズ切り替えの表示だけを処理し、RAW 撮影要求や保存設定には触れない。 */
class RawLensMotion17(
    runtime: HostRuntime,
    context: Any?,
    layer: Any,
    from: Int,
    to: Int,
    completed: Runnable,
) {
    private val runtime: HostRuntime
    private val layer: Any
    private val snapshot: View
    private val blur: View
    private val preview: SurfaceView
    private val completed: Runnable
    private val ratio: Float
    private val stockCurve: MutableList<ZoomCurve.Point?>?
    private val curveDuration: Int
    private val snapshotHadPivot: Boolean
    private val snapshotPivotX: Float
    private val snapshotPivotY: Float
    private val timeout: Runnable = Runnable { this.finish() }
    private var zoom: ValueAnimator? = null
    private var fade: ValueAnimator? = null
    private var previewReady: Boolean = false
    private var travelFinished: Boolean = false
    private var finished: Boolean = false

    init {
        check(from != to)
        this.runtime = runtime
        this.layer = layer
        this.completed = completed
        stockCurve = StockZoomCurves.read(runtime, from, to)
        curveDuration = if (stockCurve == null) 0 else ZoomCurve.duration(stockCurve)
        val binding = Reflect.get(layer, "mViewBinding")
        snapshot = (Reflect.get(binding!!, "h") as View?)!!
        blur = (Reflect.get(binding!!, "g") as View?)!!
        val candidate =
            Reflect.call(Reflect.call(context!!, "getPreviewManager")!!, "getSurfaceView")
                as SurfaceView?
        check(!(candidate == null || candidate.width <= 0 || candidate.height <= 0)) {
            "Preview surface is not laid out"
        }
        preview = candidate
        ratio =
            RawLensMotion17.fieldOfViewScale(runtime, to) /
                RawLensMotion17.fieldOfViewScale(runtime, from)
        check(ratio.isFinite() && ratio in 0.05f..20f) {
            "Unknown lens field of view"
        }
        check(abs(ratio - 1f) > 0.001f)
        snapshotHadPivot = snapshot.isPivotSet
        snapshotPivotX = snapshot.pivotX
        snapshotPivotY = snapshot.pivotY
    }

    fun owns(candidate: Any?): Boolean {
        return !finished && layer === candidate
    }

    fun start() {
        try {
            Reflect.call(layer, "cancelAllAnimator")
            val type =
                DexSymbols.findClass(
                    "com.samsung.android.app.galaxyraw.interfaces.PreviewAnimationLayerManager\$PreviewAnimationType",
                    false,
                    runtime.loader,
                )
            Reflect.field(layer.javaClass, "mCurrentAnimationType")!!.set(
                layer,
                Reflect.value(type, "PREVIEW_CHANGE"),
            )
            Reflect.field(layer.javaClass, "mSnapShotTaken")!!.setBoolean(layer, true)
        } catch (error: ReflectiveOperationException) {
            runtime.fail(error)
            finish()
            return
        }
        blur.setAlpha(1f)
        blur.setVisibility(if (ratio < 1f) View.VISIBLE else View.GONE)
        snapshot.setVisibility(View.VISIBLE)
        snapshot.setAlpha(1f)
        val sw = if (snapshot.width > 0) snapshot.width else preview.width
        val sh = if (snapshot.height > 0) snapshot.height else preview.height
        snapshot.pivotX = sw / 2f
        snapshot.pivotY = sh / 2f
        runtime.main.postDelayed(timeout, 1200L)
        startTravel()
        ModernHook.log(
            ("Expert RAW lens motion: field-of-view ratio=" +
                ratio +
                "; stock curve=" +
                (stockCurve != null)),
        )
    }

    fun onPreviewReady() {
        if (finished || previewReady) return
        previewReady = true
        maybeFade()
    }

    private fun startTravel() {
        val animator = ValueAnimator.ofFloat(0f, 1f)
        zoom = animator
        // 純正カーブの緩急をそのまま使い、取得できなかったときだけ補間する。
        animator.interpolator =
            if (stockCurve != null) LinearInterpolator()
            else TimeInterpolator { LensMotionTiming.phase(it) }
        val nativeDuration =
            if (stockCurve != null) curveDuration
            else if (min(ratio, 1f / ratio) < 0.34f) 800 else 200
        animator.duration = LensMotionTiming.duration(nativeDuration).toLong()
        animator.addUpdateListener { value ->
            if (finished) return@addUpdateListener
            val fraction = value.animatedValue as Float
            val progress =
                if (stockCurve == null) fraction
                else {
                    val first = stockCurve.first()!!.zoom
                    val last = stockCurve.last()!!.zoom
                    val current = ZoomCurve.valueAt(stockCurve, Math.round(fraction * curveDuration))
                    ((current - first) / (last - first)).coerceIn(0f, 1f)
                }
            val scale = 1f + (ratio - 1f) * progress
            snapshot.scaleX = scale
            snapshot.scaleY = scale
        }
        animator.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (finished) return
                    travelFinished = true
                    maybeFade()
                }
            },
        )
        animator.start()
    }

    private fun maybeFade() {
        if (finished || !previewReady || !travelFinished || fade != null) return
        runtime.main.removeCallbacks(timeout)
        val animator = ValueAnimator.ofFloat(1f, 0f)
        fade = animator
        animator.duration = 110L
        animator.interpolator = TimeInterpolator { LensMotionTiming.phase(it) }
        animator.addUpdateListener {
            val alpha = it.animatedValue as Float
            snapshot.alpha = alpha
            blur.alpha = alpha
        }
        animator.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finish()
                }
            },
        )
        animator.start()
    }

    fun finish() {
        if (finished) return
        finished = true
        runtime.main.removeCallbacks(timeout)
        zoom?.cancel()
        fade?.cancel()
        if (snapshotHadPivot) {
            snapshot.pivotX = snapshotPivotX
            snapshot.pivotY = snapshotPivotY
        } else {
            // 元が自動設定なら、未レイアウト時の原点を固定せず次のサイズ変更にも追従させる。
            snapshot.resetPivot()
        }
        snapshot.setScaleX(1f)
        snapshot.setScaleY(1f)
        snapshot.setAlpha(1f)
        snapshot.setVisibility(View.GONE)
        blur.setAlpha(1f)
        blur.setVisibility(View.GONE)
        try {
            Reflect.call(layer, "cancelPreviewAnimation")
        } catch (error: ReflectiveOperationException) {
            runtime.fail(error)
        }
        completed.run()
        ModernHook.log("Expert RAW lens motion: restored; new preview=" + previewReady)
    }

    companion object {
        @JvmStatic
        @Throws(Exception::class)
        private fun fieldOfViewScale(runtime: HostRuntime, cameraId: Int): Float {
            val ids =
                DexSymbols.findClass(
                    "com.samsung.android.app.galaxyraw.engine.request.CameraId",
                    false,
                    runtime.loader,
                )
            val deviceId: Int =
                Reflect.method(ids, "getDeviceId", Int::class.javaPrimitiveType)!!.invoke(
                    null,
                    cameraId,
                ) as Int
            val manager =
                checkNotNull(
                    runtime.context.getSystemService<CameraManager?>(CameraManager::class.java),
                ) {
                    "CameraManager unavailable"
                }
            val characteristics = manager.getCameraCharacteristics(deviceId.toString())
            val focalLengths =
                characteristics.get<FloatArray?>(
                    CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS,
                )
            val sensor =
                characteristics.get<SizeF?>(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            check(
                !(focalLengths == null ||
                    focalLengths.size == 0 ||
                    sensor == null ||
                    sensor.getWidth() <= 0),
            ) {
                "Lens geometry is unavailable"
            }
            return focalLengths[0] / sensor.getWidth()
        }
    }
}
