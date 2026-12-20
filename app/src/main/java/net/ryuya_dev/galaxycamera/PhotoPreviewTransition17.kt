package net.ryuya_dev.galaxycamera

import android.animation.TimeInterpolator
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
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams
import android.widget.ImageView
import android.widget.ImageView.ScaleType
import kotlin.concurrent.Volatile
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** プレビュー本体を変形せず、同じ位置に重ねた画像だけでレンズ間の画角をつなぐ。 */
class PhotoPreviewTransition17(
    private val runtime: HostRuntime,
    preview: SurfaceView?,
    private val from: Float,
    private val to: Float,
    private val completed: Runnable,
    private var previousTransition: PhotoPreviewTransition17? = null,
) {
    private val preview = requireNotNull(preview)
    private val parent = requireNotNull(this.preview.parent as? FrameLayout)
    private val width = this.preview.width
    private val height = this.preview.height
    private val zoomOut = to < from
    private val arrival = ZoomArrivalTracker(from, to)
    private var readyScheduled = false
    private var failure: Runnable? = null
    private var cover: FrameLayout? = null
    private var background: ImageView? = null
    private var snapshot: ImageView? = null
    private var blurredSnapshot: ImageView? = null
    private var incomingView: ImageView? = null
    private var incomingPending = false
    private var ready = false
    private var fading = false
    private var travelFinished = false
    private var latestProgress = 0f
    private var currentZoom = from

    @Volatile private var copied = false
    @Volatile private var retired = false
    @Volatile private var closed = false

    private val copyTimeout = Runnable { copyFailed() }
    private val incomingTimeout = Runnable {
        incomingPending = false
        maybeFade()
    }
    private val notifyReady = Runnable {
        if (closed || retired || fading) return@Runnable
        ready = true
        if (zoomOut && !travelFinished && latestProgress < 0.85f && samePreview()) {
            captureIncoming()
        } else {
            maybeFade()
        }
    }
    private val handoffTimeout = Runnable { startFade(95L) }

    init {
        require(
            width > 0 && height > 0 && samePreview() &&
                from.isFinite() && to.isFinite() && from > 0f && to > 0f && from != to
        ) { "Preview cannot be captured" }
    }

    /** 最終倍率をカメラへ送る前にプレビューを複製する。 */
    fun capture(captured: Runnable, fallback: Runnable?) {
        failure = fallback
        runtime.main.postDelayed(copyTimeout, 250L)
        requestCopy(if (zoomOut) 768f else 960f) { pixels ->
            if (pixels == null) {
                copyFailed()
                return@requestCopy
            }
            runtime.main.removeCallbacks(copyTimeout)
            try {
                attachCover(pixels)
            } catch (unavailable: RuntimeException) {
                // 複製中に親ビューが無効になった場合はカメラへの連続送信に戻す。
                pixels.recycle()
                copyFailed()
                return@requestCopy
            } catch (unavailable: OutOfMemoryError) {
                pixels.recycle()
                copyFailed()
                return@requestCopy
            }
            closePrevious()
            failure = null
            copied = true
            runtime.main.postDelayed(handoffTimeout, 650L)
            captured.run()
        }
    }

    /** 画面全体ではなく、カバーの下にあるプレビューのバッファだけを取得する。 */
    private fun requestCopy(maxEdge: Float, onResult: (Bitmap?) -> Unit) {
        val reduction = min(1f, maxEdge / max(width, height))
        val pixels = try {
            Bitmap.createBitmap(
                max(1, Math.round(width * reduction)),
                max(1, Math.round(height * reduction)),
                Config.ARGB_8888,
            )
        } catch (unavailable: OutOfMemoryError) {
            return onResult(null)
        } catch (unavailable: IllegalArgumentException) {
            return onResult(null)
        }
        try {
            PixelCopy.request(
                preview,
                pixels,
                { result ->
                    // タイムアウト時も書き込み中の画像はコールバックが返るまで破棄しない。
                    if (closed || retired) {
                        pixels.recycle()
                    } else if (result != PixelCopy.SUCCESS || !samePreview()) {
                        pixels.recycle()
                        onResult(null)
                    } else {
                        onResult(pixels)
                    }
                },
                runtime.main,
            )
        } catch (unavailable: RuntimeException) {
            pixels.recycle()
            onResult(null)
        } catch (unavailable: OutOfMemoryError) {
            pixels.recycle()
            onResult(null)
        }
    }

    private fun attachCover(pixels: Bitmap) {
        pixels.prepareToDraw()
        val overlay = FrameLayout(preview.context)
        overlay.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        overlay.clipChildren = true
        overlay.clipToPadding = true
        overlay.translationX = preview.translationX
        overlay.translationY = preview.translationY
        overlay.scaleX = preview.scaleX
        overlay.scaleY = preview.scaleY
        if (zoomOut) {
            background = image(pixels).also {
                it.setRenderEffect(backgroundBlur)
                overlay.addView(it, LayoutParams(-1, -1))
            }
        }
        snapshot = image(pixels).also {
            if (zoomOut) softenEdges(it)
            overlay.addView(it, LayoutParams(-1, -1))
        }
        if (!zoomOut) {
            // 効果と画像を使い回し、各フレームでは拡大率と不透明度だけを変える。
            val span = ln(to.toDouble() / from).toFloat()
            val blurRadius = (5f + 2.5f * span).coerceIn(5f, 9f)
            blurredSnapshot = image(pixels).also {
                it.alpha = 0f
                it.setRenderEffect(RenderEffect.createBlurEffect(blurRadius, blurRadius, TileMode.CLAMP))
                overlay.addView(it, LayoutParams(-1, -1))
            }
        }

        // 親の余白を除いた実座標を使い、グリッドやフォーカス枠の下に挿入する。
        val position = LayoutParams(width, height, Gravity.TOP or Gravity.START)
        position.leftMargin = preview.left - parent.paddingLeft
        position.rightMargin = parent.width - parent.paddingRight - preview.right
        position.topMargin = preview.top - parent.paddingTop
        val previewIndex = parent.indexOfChild(preview)
        check(previewIndex >= 0)
        cover = overlay
        parent.addView(overlay, previewIndex + 1, position)
    }

    private fun captureIncoming() {
        incomingPending = true
        runtime.main.postDelayed(incomingTimeout, 80L)
        requestCopy(768f) { pixels ->
            val overlay = cover
            if (closed || retired || !incomingPending || overlay == null) {
                pixels?.recycle()
                return@requestCopy
            }
            incomingPending = false
            runtime.main.removeCallbacks(incomingTimeout)
            if (pixels == null || !samePreview()) {
                pixels?.recycle()
                maybeFade()
                return@requestCopy
            }
            val incoming: ImageView
            try {
                pixels.prepareToDraw()
                incoming = image(pixels)
                incoming.scaleTo(LensPreviewGeometry.incomingScale(to, currentZoom))
                incoming.alpha = 0f
                // ぼかした背景と縮小中の旧画像の間に、新しい広角画像を挿入する。
                overlay.addView(incoming, 1, LayoutParams(-1, -1))
                incomingView = incoming
            } catch (unavailable: RuntimeException) {
                pixels.recycle()
                maybeFade()
                return@requestCopy
            } catch (unavailable: OutOfMemoryError) {
                pixels.recycle()
                maybeFade()
                return@requestCopy
            }
            incoming.animate().alpha(1f).setDuration(55L)
                .withEndAction { background?.visibility = View.GONE }
                .start()
            snapshot?.animate()?.alpha(0f)?.setDuration(115L)?.start()
        }
    }

    private fun samePreview(): Boolean =
        preview.isAttachedToWindow && preview.parent === parent && preview.holder.surface.isValid &&
            preview.width == width && preview.height == height

    private fun image(pixels: Bitmap): ImageView =
        ImageView(preview.context).apply {
            scaleType = ScaleType.FIT_XY
            setImageBitmap(pixels)
            pivotX = this@PhotoPreviewTransition17.width / 2f
            pivotY = this@PhotoPreviewTransition17.height / 2f
            isClickable = false
            isFocusable = false
        }

    private fun ImageView.scaleTo(scale: Float) {
        scaleX = scale
        scaleY = scale
    }

    private fun copyFailed() {
        if (closed || retired || copied) return
        val fallback = failure
        close()
        ModernHook.log("Photo display handoff: native fallback")
        fallback?.run()
    }

    fun sample(zoom: Float, progress: Float, last: Boolean) {
        if (closed || retired || !copied) return
        if (!samePreview()) {
            finish()
            return
        }
        currentZoom = zoom
        latestProgress = progress
        travelFinished = last
        val scale = LensPreviewGeometry.snapshotScale(from, zoom)
        snapshot?.scaleTo(scale)
        blurredSnapshot?.let {
            it.scaleTo(scale)
            it.alpha = LensMotionTiming.zoomInBlurAlpha(from, to, progress)
        }
        incomingView?.scaleTo(LensPreviewGeometry.incomingScale(to, zoom))
        maybeFade()
    }

    /** カメラ側の複数のコールバックが同時に到着しても、通知は一度だけ予約する。 */
    fun observe(result: TotalCaptureResult) {
        if (closed || retired || !copied) return
        synchronized(arrival) {
            if (closed || retired || readyScheduled) return
            val request = result.request
            val observed =
                readZoom { request.get(ZOOM) }
                    ?: readZoom { request.get(CaptureRequest.CONTROL_ZOOM_RATIO) }
                    ?: readZoom { result.get(CaptureResult.CONTROL_ZOOM_RATIO) }
                    ?: Float.NaN
            if (arrival.observe(observed)) {
                readyScheduled = true
                runtime.main.postDelayed(notifyReady, 16L)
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
        if (closed || retired || fading || !ready) return
        if (incomingView != null) {
            // 広角画像と実映像の画角が一致するまで、両方の画像を動かし続ける。
            if (travelFinished) startFade(45L)
            return
        }
        if (incomingPending && !travelFinished) return
        if (LensMotionTiming.shouldStartOverlapFade(latestProgress, ready, zoomOut)) {
            startFade(if (zoomOut) 95L else 100L)
        }
    }

    private fun startFade(durationMillis: Long) {
        if (closed || retired || fading) return
        val overlay = cover ?: return
        fading = true
        incomingPending = false
        runtime.main.removeCallbacks(incomingTimeout)
        runtime.main.removeCallbacks(handoffTimeout)
        overlay.animate().alpha(0f).setDuration(durationMillis)
            .setInterpolator(TimeInterpolator { LensMotionTiming.phase(it) })
            .withEndAction { finish() }
            .start()
    }

    private fun finish() {
        if (closed || retired) return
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

    /** 連打時は表示中の一枚だけを静止させ、複製待ちの世代は残さない。 */
    fun retireForReplacement(): PhotoPreviewTransition17? {
        if (closed) return null
        if (cover == null) {
            val visible = previousTransition
            previousTransition = null
            close()
            return visible
        }
        synchronized(arrival) { retired = true }
        cancelUpdates()
        return this
    }

    private fun cancelUpdates() {
        runtime.main.removeCallbacks(copyTimeout)
        runtime.main.removeCallbacks(notifyReady)
        runtime.main.removeCallbacks(incomingTimeout)
        runtime.main.removeCallbacks(handoffTimeout)
        cover?.animate()?.cancel()
        incomingView?.animate()?.cancel()
        snapshot?.animate()?.cancel()
    }

    private fun closePrevious() {
        previousTransition?.close()
        previousTransition = null
    }

    fun close() {
        synchronized(arrival) {
            if (closed) return
            closed = true
        }
        closePrevious()
        failure = null
        cancelUpdates()
        cover?.let {
            parent.removeView(it)
            // 描画命令が画像を参照している場合があるため、表示済みの画像は明示的に破棄しない。
            it.removeAllViews()
        }
        cover = null
        background = null
        snapshot = null
        blurredSnapshot = null
        incomingView = null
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
