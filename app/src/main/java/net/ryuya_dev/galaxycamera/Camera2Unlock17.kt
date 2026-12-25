package net.ryuya_dev.galaxycamera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.os.Parcel
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.compat.compatibleName
import io.github.libxposed.api.XposedInterface.Chain
import java.util.ArrayList
import java.util.Arrays
import java.util.Collections
import java.util.LinkedHashSet
import java.util.Set
import java.util.WeakHashMap
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmStatic
import kotlin.math.log

/** Android の論理カメラの出力先を切り替え、対応する物理レンズをアプリに提示する。 */
class Camera2Unlock17(runtime: HostRuntime) {
    private val runtime: HostRuntime
    private val openingPhysicalLens: ThreadLocal<String?> = ThreadLocal<String?>()
    private val nativeRequestDepth: ThreadLocal<Int?> = ThreadLocal<Int?>()
    private val openedDevices: MutableMap<Any?, String?>? =
        Collections.synchronizedMap<Any?, String?>(WeakHashMap<Any?, String?>())
    @Volatile
    private var availablePhysicalLenses: MutableSet<String?>? = java.util.Set.of<String?>()

    init {
        this.runtime = runtime
    }

    @Throws(Exception::class)
    fun install() {
        exposePhysicalLensChoices()
        routeLensOpenRequests()
        routeSessionOutputs()
        ModernHook.log("Camera2 physical lens selection installed")
    }

    private fun exposePhysicalLensChoices() {
        ModernHook.findAndHookMethod(
            CameraManager::class.java,
            "getCameraIdList",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    if (call.hasThrowable() || !runtime.enabled(ConfigProvider.CAMERA2)) return
                    try {
                        val manager: CameraManager? = call.thisObject as CameraManager?
                        val logical =
                            manager!!.getCameraCharacteristics(Camera2Unlock17.LOGICAL_REAR_CAMERA)
                        val supported = LinkedHashSet<String?>(logical.getPhysicalCameraIds())
                        supported.retainAll(Camera2Unlock17.REVIEWED_PHYSICAL_LENSES!!)
                        for (physical in ArrayList<String?>(supported)) {
                            val facing =
                                manager!!
                                    .getCameraCharacteristics(physical!!)
                                    .get<Int?>(CameraCharacteristics.LENS_FACING)
                            if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK)
                                supported.remove(physical)
                        }
                        availablePhysicalLenses = Set.copyOf<String?>(supported)
                        val choices =
                            LinkedHashSet<String?>(
                                Arrays.asList<String?>(*(call.getResult() as Array<String?>))
                            )
                        supported.sortedWith(compareBy(nullsFirst()) { it }).forEach { e ->
                            choices.add(e)
                        }
                        call.setResult(choices.toTypedArray())
                    } catch (error: Throwable) {
                        runtime.fail(error)
                    }
                }
            },
        )
    }

    @Throws(Exception::class)
    private fun routeLensOpenRequests() {
        val device =
            DexSymbols.findClass(
                "android.hardware.camera2.impl.CameraDeviceImpl",
                false,
                runtime.loader,
            )
        ModernHook.hookAllConstructors(
            device,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    val physical = openingPhysicalLens.get()
                    if (!call.hasThrowable() && physical != null)
                        openedDevices!!.put(call.thisObject, physical)
                }
            },
        )
        // アプリに見せる端末 ID だけを物理レンズに合わせ、カメラサービス側のセッションは ID 0 のままにする。
        ModernHook.findAndHookMethod(
            device,
            "getId",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(call: ModernHook.Param) {
                    val physical = openedDevices!!.get(call.thisObject)
                    if (
                        !call.hasThrowable() && physical != null && nativeRequestDepth.get() == null
                    )
                        call.setResult(physical)
                }
            },
        )
        // 各要求には論理 ID が記録されるため、ビルダーの生成中は 0 を使い、公開用の getId() で物理 ID を返す。
        ModernHook.findAndHookMethod(device, "close", object : ModernHook.Callback() {
            override fun afterHookedMethod(call: ModernHook.Param) {
                if (!call.hasThrowable()) openedDevices?.remove(call.thisObject)
            }
        })
        runtime.onReloadReady { openedDevices?.isEmpty() == true }
        for (method in device.getDeclaredMethods()) {
            if (
                !java.util.Set.of<String?>(
                        "createCaptureRequest",
                        "createReprocessCaptureRequest",
                        "startStreaming",
                    )
                    .contains(method.compatibleName())
            )
                continue
            ModernHook.aroundMethod(
                method,
                ModernHook.Around { chain: Chain? ->
                    if (!openedDevices!!.containsKey(chain!!.getThisObject()))
                        return@Around chain!!.proceed()
                    val previousDepth = nativeRequestDepth.get()
                    nativeRequestDepth.set(if (previousDepth == null) 1 else previousDepth + 1)
                    try {
                        return@Around chain!!.proceed()
                    } finally {
                        if (previousDepth == null) nativeRequestDepth.remove()
                        else nativeRequestDepth.set(previousDepth)
                    }
                },
            )
        }
        for (method in CameraManager::class.java.getDeclaredMethods()) {
            if (method.compatibleName() != "openCameraDeviceUserAsync") continue
            ModernHook.hookMethod(
                method,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(call: ModernHook.Param) {
                        if (
                            !runtime.enabled(ConfigProvider.CAMERA2) ||
                                !availablePhysicalLenses!!.contains(call.args[0])
                        )
                            return
                        runtime.guard.arm()
                        val selectedPhysicalLens: String? = call.args[0] as String?
                        call.setObjectExtra("physical_lens", selectedPhysicalLens)
                        openingPhysicalLens.set(selectedPhysicalLens)
                        call.args[0] = Camera2Unlock17.LOGICAL_REAR_CAMERA
                    }

                    override fun afterHookedMethod(call: ModernHook.Param) {
                        if (call.getObjectExtra("physical_lens") != null)
                            openingPhysicalLens.remove()
                    }
                },
            )
        }
    }

    @Throws(Exception::class)
    private fun routeSessionOutputs() {
        val device =
            DexSymbols.findClass(
                "android.hardware.camera2.impl.CameraDeviceImpl",
                false,
                runtime.loader,
            )
        for (method in device.getDeclaredMethods()) {
            if (method.compatibleName() != "createCaptureSessionInternal") continue
            ModernHook.hookMethod(
                method,
                object : ModernHook.Callback() {
                    override fun beforeHookedMethod(call: ModernHook.Param) {
                        val physical = openedDevices!!.get(call.thisObject)
                        if (physical == null) return
                        try {
                            val originals: MutableList<*>? = call.args[1] as MutableList<*>?
                            val outputs = ArrayList<OutputConfiguration?>(originals!!.size)
                            for (original in originals!!) {
                                val output =
                                    Camera2Unlock17.copyOutput(original as OutputConfiguration)
                                output!!.setPhysicalCameraId(physical)
                                outputs.add(output)
                            }
                            call.args[1] = outputs
                            ModernHook.log("Camera2 session routed to physical lens " + physical)
                        } catch (error: Throwable) {
                            // 出力先の切り替えに失敗した場合は、別のレンズで撮影しない。
                            (call.thisObject as CameraDevice).close()
                            runtime.fail(error)
                        }
                    }
                },
            )
            ModernHook.deoptimize(method)
        }
    }

    companion object {
        private const val LOGICAL_REAR_CAMERA: String = "0"
        private val REVIEWED_PHYSICAL_LENSES: MutableSet<String?>? =
            java.util.Set.of<String?>("5", "6", "7")

        @JvmStatic
        private fun copyOutput(original: OutputConfiguration): OutputConfiguration? {
            val parcel = Parcel.obtain()
            try {
                original.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                return OutputConfiguration.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }
    }
}
