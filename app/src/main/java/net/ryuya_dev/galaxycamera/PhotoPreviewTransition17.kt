package net.ryuya_dev.galaxycamera

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Bitmap.Config
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader.TileMode
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureRequest.Key
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.view.Gravity
import android.view.PixelCopy
import android.view.PixelCopy.OnPixelCopyFinishedListener
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams
import android.widget.ImageView
import android.widget.ImageView.ScaleType
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min

/** 切り替え前の画像を一度だけ取得し、表示の更新周期に合わせて描画する。 */
class PhotoPreviewTransition17(
    private val runtime: HostRuntime,
    preview: SurfaceView?,
    private val from: Float,
    private val to: Float,
    private val completed: Runnable,
) {
    private val preview = requireNotNull(preview)
    private val parent = requireNotNull(this.preview.parent as? FrameLayout)
    private val width = this.preview.width
    private val height = this.preview.height
    private val arrival = ZoomArrivalTracker(from, to)
    private var readyScheduled = false
    private var failure: Runnable? = null
    private var cover: FrameLayout? = null
    private var snapshot: ImageView? = null
    private var fade: ValueAnimator? = null
    private var copyPending = true
    private var ready = false
    private var travelFinished = false
    @Volatile private var copied = false
    @Volatile private var closed = false

    private val copyTimeout = Runnable { copyFailed() }
    private val notifyReady = Runnable {
        if (closed) return@Runnable
        ready = true
        maybeFade()
    }
    private val handoffTimeout = Runnable {
        if (closed || fade != null) return@Runnable
        if (cover != null) startFade(90L) else finish()
    }

    init {
        require(
            width > 0 && height > 0 && samePreview() &&
                from.isFinite() && to.isFinite() && from > 0f && to > 0f && from != to
        ) { "Preview cannot be captured" }
    }

    /** 最終倍率をカメラへ送る前にプレビューを複製する。 */
    fun capture(captured: Runnable, fallback: Runnable?) {
        failure = fallback
        val reduction = min(1f, 1280f / max(width, height))
        val pixels: Bitmap
        try {
            pixels =
                Bitmap.createBitmap(
                    max(1, Math.round(width * reduction)),
                    max(1, Math.round(height * reduction)),
                    Config.ARGB_8888,
                )
        } catch (unavailable: OutOfMemoryError) {
            copyFailed()
            return
        } catch (unavailable: IllegalArgumentException) {
            copyFailed()
            return
        }
        runtime.main.postDelayed(copyTimeout, 250)
        try {
            PixelCopy.request(
                preview,
                pixels,
                OnPixelCopyFinishedListener { result: Int ->
                    if (closed || !copyPending) {
                        pixels.recycle()
                        return@OnPixelCopyFinishedListener
                    }
                    if (result != PixelCopy.SUCCESS || !samePreview()) {
                        pixels.recycle()
                        copyFailed()
                        return@OnPixelCopyFinishedListener
                    }
                    runtime.main.removeCallbacks(copyTimeout)
                    try {
                        attachCover(pixels)
                    } catch (unavailable: RuntimeException) {
                        // 画面の一時停止や構成変更により、複製中に親ビューが無効になることがある。
                        copyFailed()
                        return@OnPixelCopyFinishedListener
                    }
                    copyPending = false
                    failure = null
                    copied = true
                    runtime.main.postDelayed(handoffTimeout, 950L)
                    ModernHook.log("Photo display handoff: snapshot ready")
                    captured.run()
                },
                runtime.main,
            )
        } catch (unavailable: IllegalArgumentException) {
            pixels.recycle()
            copyFailed()
        }
    }

    private fun attachCover(pixels: Bitmap) {
        pixels.prepareToDraw()
        val zoomOut = to < from
        val overlay = object : FrameLayout(preview.context) {
            override fun hasOverlappingRendering(): Boolean = zoomOut
        }
        overlay.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        overlay.clipChildren = true
        overlay.clipToPadding = true
        overlay.translationX = preview.translationX
        overlay.translationY = preview.translationY
        overlay.scaleX = preview.scaleX
        overlay.scaleY = preview.scaleY
        if (zoomOut) {
            val background = image(pixels)
            background.setRenderEffect(backgroundBlur)
            overlay.addView(background, LayoutParams(-1, -1))
        }
        val picture = image(pixels)
        picture.pivotX = width / 2f
        picture.pivotY = height / 2f
        if (zoomOut) softenEdges(picture)
        overlay.addView(picture, LayoutParams(-1, -1))

        // 親の余白を除いた実座標を使い、グリッドやフォーカス枠の下に挿入する。
        val position = LayoutParams(width, height, Gravity.TOP or Gravity.START)
        position.leftMargin = preview.left - parent.paddingLeft
        position.rightMargin = parent.width - parent.paddingRight - preview.right
        position.topMargin = preview.top - parent.paddingTop
        val previewIndex = parent.indexOfChild(preview)
        check(previewIndex >= 0)
        cover = overlay
        snapshot = picture
        parent.addView(overlay, previewIndex + 1, position)
    }

    private fun samePreview(): Boolean {
        return preview.isAttachedToWindow() &&
            preview.getParent() === parent &&
            preview.getHolder().getSurface().isValid() &&
            preview.getWidth() == width &&
            preview.getHeight() == height
    }

    private fun image(pixels: Bitmap): ImageView {
        val image = ImageView(preview.getContext())
        image.setScaleType(ScaleType.FIT_XY)
        image.setImageBitmap(pixels)
        image.setClickable(false)
        image.setFocusable(false)
        return image
    }

    private fun copyFailed() {
        if (closed || !copyPending) return
        copyPending = false
        close()
        ModernHook.log("Photo display handoff: native fallback")
        failure?.run()
    }

    fun sample(zoom: Float, last: Boolean) {
        if (closed || !copied) return
        if (!samePreview()) {
            finish()
            return
        }
        val scale = LensPreviewGeometry.snapshotScale(from, zoom)
        snapshot?.let {
            it.scaleX = scale
            it.scaleY = scale
        }
        if (last) {
            travelFinished = true
            maybeFade()
        }
    }

    /** カメラ側の複数のコールバックが同時に到着しても、通知は一度だけ予約する。 */
    fun observe(result: TotalCaptureResult) {
        if (closed || !copied) return
        synchronized(arrival) {
            if (closed || readyScheduled) return
            val request = result.request
            val observed =
                readZoom { request.get(ZOOM) }
                    ?: readZoom { request.get(CaptureRequest.CONTROL_ZOOM_RATIO) }
                    ?: readZoom { result.get(CaptureResult.CONTROL_ZOOM_RATIO) }
                    ?: Float.NaN
            if (arrival.observe(observed)) {
                readyScheduled = true
                runtime.main.postDelayed(notifyReady, 40L)
            }
        }
    }

    private inline fun readZoom(read: () -> Float?): Float? =
        try {
            read()?.takeIf { it.isFinite() }
        } catch (unsupported: IllegalArgumentException) {
            // 端末が未対応のキーを拒否した場合も次のキーを試す。
            null
        }

    private fun maybeFade() {
        if (!closed && ready && travelFinished && fade == null) startFade(110L)
    }

    private fun startFade(durationMillis: Long) {
        val overlay = cover ?: return
        runtime.main.removeCallbacks(handoffTimeout)
        val animator = ValueAnimator.ofFloat(1f, 0f)
        fade = animator
        animator.duration = durationMillis
        animator.interpolator = TimeInterpolator { LensMotionTiming.phase(it) }
        animator.addUpdateListener { overlay.alpha = it.animatedValue as Float }
        animator.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finish()
                }
            }
        )
        animator.start()
    }

    private fun finish() {
        if (closed) return
        close()
        ModernHook.log("Photo display handoff: restored; new preview=" + ready)
        completed.run()
    }

    // 縮小する画像の縁と背景のぼかしを GPU 上でなじませる。
    private fun softenEdges(picture: ImageView) {
        val mask =
            RuntimeShader(
                """
                uniform shader content;
                uniform float2 size;
                uniform float edge;
                half4 main(float2 point) {
                  float2 distance = min(point, size - point);
                  float alpha = smoothstep(0.0, edge, min(distance.x, distance.y));
                  return content.eval(point) * half(alpha);
                }

                """
                    .trimIndent()
            )
        mask.setFloatUniform("size", width.toFloat(), height.toFloat())
        mask.setFloatUniform("edge", min(width, height) * 0.08f)
        picture.setRenderEffect(RenderEffect.createRuntimeShaderEffect(mask, "content"))
    }

    fun close() {
        synchronized(arrival) {
            if (closed) return
            closed = true
        }
        runtime.main.removeCallbacks(copyTimeout)
        runtime.main.removeCallbacks(notifyReady)
        runtime.main.removeCallbacks(handoffTimeout)
        fade?.cancel()
        fade = null
        cover?.let {
            parent.removeView(it)
            // 描画命令が画像を参照している場合があるため、ここでは画像を明示的に破棄しない。
            it.removeAllViews()
        }
        cover = null
        snapshot = null
    }

    companion object {
        // プレビューの大きさが変わっても同じぼかしを使える。
        private val backgroundBlur by lazy {
            RenderEffect.createBlurEffect(18f, 18f, TileMode.CLAMP)
        }
        private val ZOOM: Key<Float?> =
            Key<Float?>("samsung.android.scaler.zoomRatio", CameraMetadataTypes.float)
    }
}
