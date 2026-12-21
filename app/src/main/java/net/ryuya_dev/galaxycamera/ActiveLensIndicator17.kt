package net.ryuya_dev.galaxycamera

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** 純正のプレビュー通知に合わせて、上部の空き領域に物理レンズを表示する。 */
internal class ActiveLensIndicator17(private val rt: HostRuntime, private val camera: CameraHooks17) {
    private var resumed = WeakReference<Activity>(null)
    private var overlay: Overlay? = null
    @Volatile private var session: Session? = null

    private class Session {
        @Volatile var cameraId: String? = null
        @Volatile var runningKey: CaptureResult.Key<*>? = null
        @Volatile var selection: Selection? = null
    }

    private data class Selection(val cameraId: String, val physicalId: String)

    fun install() {
        camera.onPreviewResult { _, result ->
            val current = session ?: return@onPreviewResult
            runCatching { sample(current, result) }
        }
        camera.onPause {
            resumed.clear()
            stop()
        }
        rt.onChanged { refresh() }
        rt.onRetire {
            resumed.clear()
            stop()
        }
    }

    fun onResume(host: Activity) {
        if (resumed.get() !== host) stop()
        resumed = WeakReference(host)
        refresh()
    }

    private fun refresh() {
        val host = resumed.get()
        if (host == null || !rt.enabled(ConfigProvider.LENS_INDICATOR)) {
            stop()
            return
        }
        if (session != null) return
        runCatching {
            val strings = host.createPackageContext(BuildConfig.APPLICATION_ID, 0)
            overlay = Overlay(host, strings)
            overlay?.attach()
            session = Session()
        }.onFailure {
            stop()
            ModernHook.log("Lens indicator unavailable: ${it.javaClass.simpleName}")
        }
    }

    private fun stop() {
        session = null
        overlay?.detach()
        overlay = null
    }

    private fun sample(current: Session, result: TotalCaptureResult) {
        val cameraId = result.cameraId
        if (current.cameraId != cameraId) {
            current.cameraId = cameraId
            // 独自キーの型は機種ごとに異なるため、接続時の結果から一度だけ解決する。
            current.runningKey = runCatching {
                result.keys.firstOrNull { it.name.endsWith(".runningPhysicalId") }
            }.getOrNull()
        }
        val running = current.runningKey?.let { runCatching { result.get(it) }.getOrNull() }
        val id = ActiveLensClassifier.resolvePhysicalId(running, cameraId) {
            runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull()
        } ?: return
        val previous = current.selection
        if (previous?.physicalId == id && previous.cameraId == cameraId) return

        val selected = Selection(cameraId, id)
        current.selection = selected
        val focal = runCatching { result.get(CaptureResult.LENS_FOCAL_LENGTH) }.getOrNull()
        // 特性の照会を撮影スレッドから分離し、切り替え前の遅い応答は破棄する。
        rt.worker.post {
            if (session !== current || current.selection !== selected) return@post
            val lens = characteristics(cameraId)
            // 初回フレームに値がない機種では、公開キーの一覧からも型情報を取得する。
            if (current.runningKey == null && previous?.cameraId != cameraId) {
                val key = runCatching {
                    lens?.availableCaptureResultKeys?.firstOrNull { it.name.endsWith(".runningPhysicalId") }
                }.getOrNull()
                if (key != null && current.cameraId == cameraId) current.runningKey = key
            }
            val badge = runCatching { classify(lens, id, focal) }.getOrNull()
            rt.main.post {
                if (session === current && current.selection === selected) overlay?.show(badge)
            }
        }
    }

    private fun characteristics(id: String): CameraCharacteristics? =
        runCatching { camera.cameraCharacteristics(id) }.getOrNull()

    private data class RearLens(val physicalIds: Set<String>, val ratio: Float)

    // 物理カメラの直接指定時だけ、公開されている背面カメラをワーカーで調べる。
    private val rearLenses by lazy {
        val manager = rt.context.getSystemService(CameraManager::class.java)
        manager?.cameraIdList.orEmpty().mapNotNull { id ->
            val lens = characteristics(id) ?: return@mapNotNull null
            if (lens.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) {
                return@mapNotNull null
            }
            val ratio = UltraTeleDeviceSupport.focalRatio(lens) ?: return@mapNotNull null
            RearLens(lens.physicalCameraIds, ratio)
        }
    }

    private fun rearReference(id: String, ratio: Float): Float? {
        val logical = rearLenses.filter { it.physicalIds.isNotEmpty() }
        return logical.firstOrNull { id in it.physicalIds }?.ratio
            ?: logical.maxByOrNull { it.physicalIds.size }?.ratio
            ?: ActiveLensClassifier.estimateWideRatio(rearLenses.map { it.ratio } + ratio)
    }

    private fun classify(current: CameraCharacteristics?, id: String, focal: Float?): LensBadge? {
        val lens = characteristics(id)
        val facing = lens?.get(CameraCharacteristics.LENS_FACING) ?: current?.get(CameraCharacteristics.LENS_FACING)
        val ratio = lens?.let(UltraTeleDeviceSupport::focalRatio)
        val reference = if (facing == CameraCharacteristics.LENS_FACING_BACK && ratio != null) {
            current?.takeIf { it.physicalCameraIds.isNotEmpty() }?.let(UltraTeleDeviceSupport::focalRatio)
                ?: runCatching { rearReference(id, ratio) }.getOrNull()
        } else null
        val millimeters = lens?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        return ActiveLensClassifier.classify(facing, ratio, reference, millimeters ?: focal)
    }

    /** 純正のレイアウトが再生成された場合も、新しいコンテナ内へ付け替える。 */
    private inner class Overlay(private val host: Activity, private val strings: Context) {
        private val content = host.requireViewById<View>(android.R.id.content)
        private val areaId = resourceId("quick_setting_indicator_list_area")
        private val topId = resourceId("top_area")
        private val listId = resourceId("quick_setting_indicator_list")
        private val entryButtonId = resourceId("quick_setting_entry_button")
        private val start = dp(16)
        private val gap = dp(8)
        private var badge: LensBadge? = null
        private var compactHeight: Int? = null
        private var labelUpdatePending = false
        private val deferredLabelUpdate = Runnable {
            labelUpdatePending = false
            updateLabel(badge)
        }
        private var iconEdges = IntArray(0)
        private var edgeCount = 0
        private var container: ViewGroup? = null
        private var icons: View? = null
        private var observer: ViewTreeObserver? = null
        private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
        private val globalLayout = ViewTreeObserver.OnGlobalLayoutListener {
            runCatching { bind() }.onFailure {
                stop()
                ModernHook.log("Lens indicator layout unavailable: ${it.javaClass.simpleName}")
            }
        }
        private val beforeDraw = ViewTreeObserver.OnPreDrawListener {
            // アニメーション中の移動や表示状態だけの変化はレイアウト通知が来ない。
            val previewing = pill.text.isNotEmpty() && container?.isShown == true &&
                !host.isFinishing && !host.isDestroyed && rt.enabled(ConfigProvider.LENS_INDICATOR) &&
                runCatching { camera.isPreviewing() }.getOrDefault(false)
            if (!previewing) {
                if (pill.visibility != View.GONE) pill.visibility = View.GONE
            } else if (pill.visibility == View.GONE) pill.visibility = View.INVISIBLE
            else position()
            true
        }
        private val pill = TextView(host).apply {
            background = null
            setTextColor(0xFFFCFCFC.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f)
            val samsung = Typeface.create("sec", Typeface.NORMAL)
            typeface = if (samsung == Typeface.DEFAULT) Typeface.create("sans-serif-medium", Typeface.NORMAL)
                else Typeface.create(samsung, 600, false)
            setShadowLayer(dpF(1.5f), 0f, dpF(0.5f), 0x80000000.toInt())
            setPadding(dp(4), dp(2), dp(4), dp(2))
            maxLines = 1
            includeFontPadding = false
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }

        private fun dpF(value: Float) = value * host.resources.displayMetrics.density
        private fun dp(value: Int) = dpF(value.toFloat()).roundToInt()

        @SuppressLint("DiscouragedApi")
        private fun resourceId(name: String) = host.resources.getIdentifier(name, "id", host.packageName)

        fun attach() {
            observer = content.viewTreeObserver.also {
                it.addOnGlobalLayoutListener(globalLayout)
                it.addOnPreDrawListener(beforeDraw)
            }
            bind()
        }

        fun detach() {
            val tree = observer?.takeIf { it.isAlive } ?: content.viewTreeObserver
            tree.removeOnGlobalLayoutListener(globalLayout)
            tree.removeOnPreDrawListener(beforeDraw)
            observer = null
            unbind()
        }

        private fun unbind() {
            cancelPendingLabelUpdate()
            compactHeight = null
            pill.visibility = View.GONE
            icons?.removeOnLayoutChangeListener(layoutListener)
            icons = null
            pill.removeOnLayoutChangeListener(layoutListener)
            container?.removeOnLayoutChangeListener(layoutListener)
            (pill.parent as? ViewGroup)?.removeView(pill)
            container = null
        }

        private fun bind() {
            val area = host.findViewById<View>(areaId) as? ViewGroup
                ?: host.findViewById<View>(topId) as? ViewGroup
                ?: return unbind()
            val containerChanged = container !== area || pill.parent !== area
            if (containerChanged) {
                unbind()
                rt.guard.arm()
                container = area
                when (area) {
                    is FrameLayout -> area.addView(pill, FrameLayout.LayoutParams(
                        WRAP_CONTENT, WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL,
                    ).apply { marginStart = start })
                    is RelativeLayout -> area.addView(pill, RelativeLayout.LayoutParams(
                        WRAP_CONTENT, WRAP_CONTENT,
                    ).apply {
                        addRule(RelativeLayout.ALIGN_PARENT_START)
                        addRule(RelativeLayout.CENTER_VERTICAL)
                        marginStart = start
                    })
                    is LinearLayout -> area.addView(pill, linearParams(area))
                    // 制約の型に依存せず、親に適切なパラメータを作らせてから位置を合わせる。
                    else -> area.addView(pill, WRAP_CONTENT, WRAP_CONTENT)
                }
                pill.addOnLayoutChangeListener(layoutListener)
                area.addOnLayoutChangeListener(layoutListener)
            }
            val list = area.findViewById<View>(listId)
            if (icons !== list) {
                icons?.removeOnLayoutChangeListener(layoutListener)
                icons = list
                list?.addOnLayoutChangeListener(layoutListener)
            }
            // レンズが変わらなくても、付け替え先の向きに合わせて表記を選び直す。
            if (containerChanged && badge != null) show(badge)
        }

        // 並び方向の占有幅または高さを相殺し、純正アイコンを押し出さない。
        private fun linearParams(area: LinearLayout): LinearLayout.LayoutParams {
            val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            pill.measure(unspecified, unspecified)
            return LinearLayout.LayoutParams(pill.measuredWidth, pill.measuredHeight).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                marginStart = start
                if (area.orientation == LinearLayout.HORIZONTAL) marginEnd = -width - start
                else bottomMargin = -height
            }
        }

        fun show(badge: LensBadge?) {
            this.badge = badge
            val area = container
            if (area != null && area.width > 0 && area.height > 0) {
                val rotation = readIcons(area)
                compactHeight = if (isQuarterTurnRotation(rotation)) area.height else null
            }
            updateLabel(badge)
        }

        private fun cancelPendingLabelUpdate() {
            if (!labelUpdatePending) return
            pill.removeCallbacks(deferredLabelUpdate)
            labelUpdatePending = false
        }

        private fun updateLabel(badge: LensBadge?) {
            cancelPendingLabelUpdate()
            val height = compactHeight
            val label = if (height != null && badge != null) badge.compactLabel() else when (badge) {
                LensBadge.Front -> strings.getString(R.string.lens_badge_front)
                LensBadge.UltraWide -> strings.getString(R.string.lens_badge_ultra_wide)
                LensBadge.Wide -> strings.getString(R.string.lens_badge_wide)
                is LensBadge.Tele -> strings.getString(R.string.lens_badge_tele, badge.nominalZoom)
                is LensBadge.SuperTele -> strings.getString(R.string.lens_badge_super_tele, badge.nominalZoom)
                is LensBadge.FocalLength -> strings.getString(R.string.lens_badge_focal, badge.millimeters)
                null -> ""
            }
            pill.textScaleX = 1f
            if (height != null && label.isNotEmpty()) {
                val available = height - pill.paddingLeft - pill.paddingRight
                val width = pill.paint.measureText(label)
                pill.textScaleX = computeCompactTextScaleX(available, width, marginPx = dp(2))
            }
            pill.text = label
            val area = container
            if (area is LinearLayout) pill.layoutParams = linearParams(area)
            pill.visibility = if (badge == null) View.GONE else View.INVISIBLE
        }

        private fun position() {
            val area = container ?: return
            if (area.width <= 0 || area.height <= 0 || pill.visibility == View.GONE) return
            val rotation = readIcons(area)
            val height = if (isQuarterTurnRotation(rotation)) area.height else null
            if (height != compactHeight) {
                compactHeight = height
                // レイアウト通知中の文字変更は再計測の要求が消えるため、完了後に最新の表記を適用する。
                if (pill.isInLayout || area.isInLayout) {
                    pill.visibility = View.INVISIBLE
                    if (!labelUpdatePending) {
                        labelUpdatePending = true
                        pill.post(deferredLabelUpdate)
                    }
                } else {
                    updateLabel(badge)
                }
                return
            }
            if (labelUpdatePending) return
            val layout = pill.layout
            if (layout == null && pill.text.isNotEmpty()) {
                pill.visibility = View.INVISIBLE
                if (!pill.isLayoutRequested && !pill.isInLayout && !area.isInLayout) pill.requestLayout()
                return
            }
            if (pill.pivotX != pill.width / 2f) pill.pivotX = pill.width / 2f
            if (pill.pivotY != pill.height / 2f) pill.pivotY = pill.height / 2f
            if (pill.rotation != rotation) pill.rotation = rotation
            val placement = computeLensIndicatorPlacement(
                area.width, area.height, pill.width, pill.height, start, rotation,
                area.layoutDirection == View.LAYOUT_DIRECTION_RTL, iconEdges, edgeCount, gap,
            )
            val visible = placement != null && layout?.lineCount == 1 && layout.getLineEnd(0) == pill.text.length
            if (placement != null) {
                if (pill.x != placement.x) pill.x = placement.x
                if (pill.y != placement.y) pill.y = placement.y
            }
            val visibility = if (visible) View.VISIBLE else View.INVISIBLE
            if (pill.visibility != visibility) pill.visibility = visibility
        }

        /** 表示中のアイコンだけを数え、一覧が空なら補助ボタンや親の回転を参照する。 */
        private fun readIcons(area: ViewGroup): Float {
            edgeCount = 0
            var iconRotation: Float? = null
            val list = icons
            if (list != null && list.isShown && list.alpha > 0.01f) {
                val count = if (list is ViewGroup) list.childCount else 1
                if (iconEdges.size < count * 2) iconEdges = IntArray(count * 2)
                for (index in 0 until count) {
                    val child = if (list is ViewGroup) list.getChildAt(index) ?: continue else list
                    if (!child.isShown || child.width <= 0 || child.height <= 0 || child.alpha <= 0.01f) continue
                    if (iconRotation == null) iconRotation = child.rotation
                    boundsInAncestorX(child, area)
                }
            }
            val buttonRotation = if (iconRotation == null) {
                host.findViewById<View>(entryButtonId)?.takeIf { it.isShown }?.rotation
            } else null
            val parentRotation = if (iconRotation == null && buttonRotation == null) ancestorRotation(area) else 0f
            return resolveIndicatorRotation(iconRotation, buttonRotation, parentRotation)
        }

        private fun ancestorRotation(area: View): Float {
            var current: View? = area
            var rotation = 0f
            while (current != null) {
                rotation += current.rotation
                current = current.parent as? View
            }
            return rotation
        }

        /** 回転の影響を受けない配置座標と移動量を積算し、端数は占有範囲の外側に丸める。 */
        private fun boundsInAncestorX(view: View, ancestor: ViewGroup) {
            var child = view
            var left = 0f
            while (child !== ancestor) {
                val parent = child.parent as? ViewGroup ?: return
                left += child.left + child.translationX - parent.scrollX
                child = parent
            }
            iconEdges[edgeCount++] = floor(left).toInt()
            iconEdges[edgeCount++] = ceil(left + view.width).toInt()
        }
    }
}
