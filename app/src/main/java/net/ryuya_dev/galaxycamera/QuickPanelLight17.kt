package net.ryuya_dev.galaxycamera

import android.os.Bundle
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.Boolean as JavaBoolean
import java.lang.ref.WeakReference
import kotlin.concurrent.Volatile

/** タイル操作中だけ要求状態を共有し、再入時は外側の操作の状態を復元する。 */
internal fun executeQuickPanelTileClick(
    tileClick: ThreadLocal<Boolean?>,
    requestedTileState: ThreadLocal<Boolean?>,
    relayEnabled: Boolean,
    cameraTorchEnabled: Boolean,
    tileInstance: Any?,
    onFailure: (Throwable) -> Unit,
    proceed: () -> Any?,
): Any? {
    val previousClick = tileClick.get()
    val previousRequested = requestedTileState.get()
    try {
        tileClick.set(true)
        if (relayEnabled) {
            try {
                val target = checkNotNull(tileInstance)
                val state = checkNotNull(Reflect.get(target, "mState"))
                val valueField = checkNotNull(Reflect.field(state.javaClass, "value"))
                valueField.setBoolean(state, cameraTorchEnabled)
                requestedTileState.set(!cameraTorchEnabled)
            } catch (error: Throwable) {
                // 標準処理に戻す前に、外側の操作を含めて中継用の状態を隠す。
                tileClick.remove()
                requestedTileState.remove()
                onFailure(error)
            }
        } else {
            requestedTileState.remove()
        }
        return proceed()
    } finally {
        if (previousClick == null) tileClick.remove() else tileClick.set(previousClick)
        if (previousRequested == null) requestedTileState.remove() else requestedTileState.set(previousRequested)
    }
}

/** Samsung のタイルと安全確認を維持し、カメラが使用中のライト操作だけを中継する。 */
class QuickPanelLight17(runtime: HostRuntime) {
    private val runtime: HostRuntime
    @Volatile private var cameraAvailable: Boolean = false
    @Volatile private var cameraTorchEnabled: Boolean = false
    @Volatile private var controller: WeakReference<Any?> = WeakReference<Any?>(null)
    private val tileClick: ThreadLocal<Boolean?> = ThreadLocal<Boolean?>()
    private val requestedTileState: ThreadLocal<Boolean?> = ThreadLocal<Boolean?>()
    private val refreshLease: Runnable = Runnable { this.readCameraState() }

    init {
        this.runtime = runtime
    }

    private fun rememberController(instance: Any?) {
        if (instance != null && controller.get() !== instance) controller = WeakReference(instance)
    }

    @Throws(Exception::class)
    fun install() {
        val loader = runtime.loader
        val flashlight =
            DexSymbols.findClass(
                "com.android.systemui.statusbar.policy.FlashlightControllerImpl",
                false,
                loader,
            )
        val tile =
            DexSymbols.findClass("com.android.systemui.qs.tiles.FlashlightTile", false, loader)
        val expandable =
            DexSymbols.findClass("com.android.systemui.animation.Expandable", false, loader)
        ModernHook.hookAllConstructors(
            flashlight,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    if (!call.hasThrowable()) rememberController(call.thisObject)
                }
            },
        )
        ModernHook.findAndHookMethod(
            flashlight,
            "isAvailable",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    rememberController(call.thisObject)
                    if (call.hasThrowable() || !relayEnabled()) return
                    try {
                        val samsung = Reflect.get(call.thisObject!!, "mSecFlashlightController")
                        if (
                            samsung != null &&
                                (Reflect.call(samsung, "isThermalRestricted") as Boolean ||
                                    Reflect.call(samsung, "isFlashlightBlinking") as Boolean)
                        )
                            return
                        call.setResult(true)
                    } catch (error: Throwable) {
                        runtime.fail(error)
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            flashlight,
            "isEnabled",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    rememberController(call.thisObject)
                    if (!call.hasThrowable() && relayEnabled()) call.setResult(cameraTorchEnabled)
                }
            },
        )
        ModernHook.aroundMethod(Reflect.method(tile, "handleClick", expandable)!!) { chain ->
            executeQuickPanelTileClick(
                tileClick = tileClick,
                requestedTileState = requestedTileState,
                relayEnabled = relayEnabled(),
                cameraTorchEnabled = cameraTorchEnabled,
                tileInstance = chain.thisObject,
                onFailure = runtime::fail,
            ) { chain.proceed() }
        }
        ModernHook.findAndHookMethod(
            flashlight,
            "setFlashlight",
            Boolean::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    rememberController(call.thisObject)
                    val enable: Boolean =
                        (if (requestedTileState.get() != null) requestedTileState.get()
                        else call.args[0] as Boolean)!!
                    if (!relayEnabled() || (enable && JavaBoolean.TRUE != tileClick.get())) return
                    try {
                        val samsung = Reflect.get(call.thisObject!!, "mSecFlashlightController")
                        if (
                            enable &&
                                samsung != null &&
                                Reflect.call(samsung, "isThermalRestricted") as Boolean
                        )
                            return
                        runtime.guard.arm()
                        call.setResult(null)
                        runtime.worker.post(Runnable { sendRequest(enable) })
                    } catch (error: Throwable) {
                        runtime.fail(error)
                    }
                }
            },
        )
        val tileState =
            DexSymbols.findClass("com.android.systemui.plugins.qs.QSTile\$State", false, loader)
        ModernHook.findAndHookMethod(
            tile,
            "handleUpdateState",
            tileState,
            Any::class.java,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(call: ModernHook.Param) {
                    // パネル再表示時は古いキャッシュの代わりにカメラから届いた状態を表示する。
                    if (relayEnabled()) call.args[1] = cameraTorchEnabled
                }
            },
        )
        // カメラと競合する明るさ・点滅の個別操作は中継中だけ無効にする。
        ModernHook.findAndHookMethod(
            tile,
            "isDetailAvailable",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    if (!call.hasThrowable() && relayEnabled()) call.setResult(false)
                }
            },
        )
        runtime.observe(requireNotNull(CameraLightRelay.STATE_URI), ::readCameraState)
        runtime.onReloadReady { !cameraAvailable }
        runtime.onChanged(Runnable { runtime.worker.post(Runnable { this.readCameraState() }) })
        runtime.worker.post(Runnable { this.readCameraState() })
        runtime.ready()
    }

    private fun relayEnabled(): Boolean {
        return cameraAvailable && runtime.enabled(ConfigProvider.PANEL_LIGHT)
    }

    private fun sendRequest(enable: Boolean) {
        try {
            val input = Bundle()
            input.putBoolean("enabled", enable)
            val result =
                runtime.context
                    .getContentResolver()
                    .call(ConfigProvider.URI!!, "light_request", null, input)
            ModernHook.log(
                ("Camera light request=" +
                    enable +
                    "; accepted=" +
                    (result != null && result.getBoolean("accepted")))
            )
            if (result == null || !result.getBoolean("accepted")) readCameraState()
        } catch (error: RuntimeException) {
            cameraAvailable = false
            notifyTile()
        }
    }

    private fun readCameraState() {
        runtime.worker.removeCallbacks(refreshLease)
        val previousAvailable: Boolean = cameraAvailable
        val previousEnabled: Boolean = cameraTorchEnabled
        try {
            val state =
                runtime.context
                    .getContentResolver()
                    .call(ConfigProvider.URI!!, "light_read", null, null)
            cameraAvailable = state != null && state.getBoolean("available")
            cameraTorchEnabled = cameraAvailable && state!!.getBoolean("enabled")
        } catch (error: RuntimeException) {
            cameraAvailable = false
            cameraTorchEnabled = false
        }
        if (previousAvailable != cameraAvailable || previousEnabled != cameraTorchEnabled) {
            ModernHook.log(
                "Camera light state available=" +
                    cameraAvailable +
                    "; enabled=" +
                    cameraTorchEnabled
            )
            notifyTile()
        }
        if (cameraAvailable) runtime.worker.postDelayed(refreshLease, 1000)
    }

    private fun notifyTile() {
        runtime.main.post(
            Runnable {
                val current = controller.get()
                if (current == null) return@Runnable
                try {
                    val available: Boolean = Reflect.call(current, "isAvailable") as Boolean
                    val enabled: Boolean = Reflect.call(current, "isEnabled") as Boolean
                    val dispatch =
                        Reflect.method(
                            current.javaClass,
                            "dispatchListeners",
                            Int::class.javaPrimitiveType,
                            Boolean::class.javaPrimitiveType,
                        )
                    dispatch!!.invoke(current, 2, available)
                    dispatch!!.invoke(current, 1, enabled)
                } catch (error: Throwable) {
                    runtime.fail(error)
                }
            }
        )
    }
}
