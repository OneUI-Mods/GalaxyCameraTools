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
    private val snapshotState: ViewState
    private val blurState: ViewState
    private val timeout: Runnable = Runnable { this.finish() }
    private var zoom: ValueAnimator? = null
    private var fade: ValueAnimator? = null
    private var previewReady: Boolean = false
    private var fraction = 0f
    private var finished: Boolean = false

    init {
        check(from != to)
        this.runtime = runtime
        this.layer = layer
        this.completed = completed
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
        snapshotState = ViewState(snapshot)
        blurState = ViewState(blur)
    }

    /** 純正の切り替えが既に始まっている場合があるため、元の状態を保存するのは支点だけ。 */
    private class ViewState(private val view: View) {
        private val hasPivot = view.isPivotSet
        private val pivotX = view.pivotX
        private val pivotY = view.pivotY

        fun resetAndHide() {
            if (hasPivot) {
                view.pivotX = pivotX
                view.pivotY = pivotY
            } else {
                view.resetPivot()
            }
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
            view.visibility = View.GONE
        }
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
        ModernHook.log("Expert RAW lens motion: field-of-view ratio=" + ratio)
    }

    fun onPreviewReady() {
        if (finished || previewReady) return
        previewReady = true
        maybeFade()
    }

    private fun startTravel() {
        val animator = ValueAnimator.ofFloat(0f, 1f)
        zoom = animator
        // 経過率は線形のまま渡し、ズーム倍率の計算時に一度だけ緩急を付ける。
        animator.interpolator = LinearInterpolator()
        animator.duration = LensMotionTiming.durationForZoom(1f, ratio).toLong()
        animator.addUpdateListener { value ->
            if (finished) return@addUpdateListener
            fraction = value.animatedValue as Float
            val scale = LensMotionTiming.zoomAt(1f, ratio, fraction)
            snapshot.scaleX = scale
            snapshot.scaleY = scale
            maybeFade()
        }
        animator.start()
    }

    private fun maybeFade() {
        if (finished || fade != null ||
            !LensMotionTiming.shouldStartOverlapFade(fraction, previewReady, ratio < 1f)
        ) return
        runtime.main.removeCallbacks(timeout)
        val animator = ValueAnimator.ofFloat(1f, 0f)
        fade = animator
        animator.duration = 95L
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
        zoom = null
        fade = null
        try {
            snapshotState.resetAndHide()
            blurState.resetAndHide()
            Reflect.call(layer, "cancelPreviewAnimation")
        } catch (error: ReflectiveOperationException) {
            runtime.fail(error)
        } finally {
            completed.run()
        }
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
