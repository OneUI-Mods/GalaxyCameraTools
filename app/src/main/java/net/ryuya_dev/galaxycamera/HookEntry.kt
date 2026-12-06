package net.ryuya_dev.galaxycamera

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import net.ryuya_dev.galaxycamera.compat.DexKitConfig
import net.ryuya_dev.galaxycamera.compat.DexRuntimeCache
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.startup.FirstUnlockGate
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

class HookEntry : XposedModule() {
    private val firstUnlock = FirstUnlockGate()
    private val main = Handler(Looper.getMainLooper())
    private var process: String? = null
    private var runtime: HostRuntime? = null
    @Volatile private var reconnectState: Array<*>? = null

    override fun onModuleLoaded(p: ModuleLoadedParam) {
        ModernHook.attach(this)
        DexRuntimeCache.configureModule(moduleApplicationInfo)
        process = p.processName
        ModernHook.log("Module loaded: $process")
    }

    override fun onPackageReady(p: PackageReadyParam) {
        val name = p.packageName
        if (!p.isFirstPackage) return
        if (name != process ||
            (Build.VERSION.SDK_INT in 35..36 &&
                (name != ConfigProvider.CAMERA || !Build.MANUFACTURER.equals("samsung", ignoreCase = true)))
        ) {
            // 対象外の補助プロセス（:screenshot等）や非対応構成はデタッチし、ホットリロード拒否によるDEXリークを防ぐ。
            detach()
            return
        }
        val loader = p.classLoader
        ModernHook.findAndHookMethod(
            Application::class.java,
            "attach",
            Context::class.java,
            object : ModernHook.Callback() {
                private var attached = false

                override fun afterHookedMethod(call: ModernHook.Param) {
                    val context = call.args[0] as? Context ?: return
                    if (attached || call.hasThrowable() || name != context.packageName) return
                    attached = true
                    firstUnlock.run(context) {
                        DexSymbols.whenPrepared(context, requireProof = !reviewedFirmware()) {
                            runCatching { install(context, loader) }
                                .onFailure { ModernHook.log("Host feature unavailable: $it") }
                        }
                    }
                }
            },
        )
    }

    override fun onHotReloading(param: HotReloadingParam): Boolean =
        MainThreadReload.run(main) handOff@{
            val current = runtime
            if (current == null) {
                val pending = reconnectState ?: return@handOff false
                param.setSavedInstanceState(pending)
            } else {
                val accepted = ModernHook.tryRetire {
                    current.prepareRetirement {
                        param.setSavedInstanceState(arrayOf(current.context, current.loader))
                    }
                }
                if (!accepted) return@handOff false
                current.finishRetirement()
                runtime = null
            }
            DexSymbols.cancelPendingPreparation()
            reconnectState = null
            true
        }

    override fun onHotReloaded(param: HotReloadedParam) {
        val state = requireNotNull(param.savedInstanceState as? Array<*>)
        val context = requireNotNull(state.getOrNull(0) as? Context)
        val loader = requireNotNull(state.getOrNull(1) as? ClassLoader)
        check(param.processName == context.packageName)
        onModuleLoaded(param)
        reconnectState = state
        check(MainThreadReload.run(main) {
            try {
                DexSymbols.whenPrepared(context, requireProof = true) {
                    if (reconnectState !== state) return@whenPrepared
                    try {
                        if (install(context, loader)) {
                            ModernHook.log(
                                "ONEUI_MODS_HOT_RELOAD package=${BuildConfig.APPLICATION_ID} " +
                                    "version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}",
                            )
                        } else {
                            ModernHook.log("Camera hot reload stopped: host contract is unavailable")
                        }
                    } catch (error: Throwable) {
                        ModernHook.log("Camera hot reload could not install host features: $error")
                    } finally {
                        reconnectState = null
                    }
                }
            } finally {
                // The old runtime is already retired. Do not retain old hook handles while
                // the new owner's discovery provider scans the APK.
                param.oldHookHandles.forEach { it.unhook() }
            }
            true
        }) { "Camera host main thread was unavailable" }
    }

    private fun install(context: Context, loader: ClassLoader): Boolean {
        val current = HostRuntime(context, loader)
        runtime = current
        try {
            val reviewed = reviewedFirmware()
            val name = context.packageName
            val fullContract = name in DexKitConfig.HOSTS && DexSymbols.provenTarget(loader)
            val resumeContract = name == ConfigProvider.CAMERA && DexSymbols.provesCameraResumeObserver(loader)
            val shutter = if (name == ConfigProvider.CAMERA) DexSymbols.shutterMenu(loader) else null
            val supported = when (Build.VERSION.SDK_INT) {
                35, 36 -> resumeContract || shutter != null
                37 -> reviewed || fullContract || resumeContract || shutter != null
                else -> false
            }
            if (!supported || !Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
                current.report("UNSUPPORTED: device / firmware")
                return false
            }
            if (!current.guard.allowed()) {
                current.ready()
                return false
            }
            val shutterInstalled = shutter != null && runCatching {
                CameraShutterSoundMenu.install(loader, shutter) { current.enabled(ConfigProvider.SHUTTER_MENU) }
            }.onFailure { ModernHook.log("Shutter sound setting unavailable: " + it.javaClass.simpleName) }.isSuccess
            val version = context.packageManager.getPackageInfo(name, 0).versionName
            when {
                Build.VERSION.SDK_INT == 37 && name == ConfigProvider.CAMERA &&
                    ((reviewed && version == "17.0.00.43") || fullContract) ->
                    CameraHooks17(current).install(resumeContract || (reviewed && version == "17.0.00.43"))
                resumeContract -> {
                    val camera = loader.loadClass("com.sec.android.app.camera.Camera")
                    CameraResumeReceivers(current).install(camera)
                    current.report(if (shutterInstalled) "LIMITED: camera startup and shutter sound setting"
                        else "LIMITED: camera startup optimization")
                }
                shutterInstalled -> current.report("LIMITED: shutter sound setting")
                name == ConfigProvider.ASSISTANT &&
                    (version == "5.0.00.7" || DexSymbols.provenTarget(loader)) ->
                    AssistantUi17(current).install()
                name == ConfigProvider.EXPERT &&
                    (version == "6.0.02.8" || DexSymbols.provenTarget(loader)) ->
                    ExpertRawHooks17(current).install()
                name == ConfigProvider.SYSTEM_UI -> QuickPanelLight17(current).install()
                name !in ConfigProvider.HOSTS.orEmpty() -> Camera2Unlock17(current).install()
                else -> {
                    current.report("UNSUPPORTED: application version $version")
                    return false
                }
            }
            return true
        } catch (error: Throwable) {
            current.fail(error)
            throw error
        }
    }

    /** ビルド番号縛りは廃止し、Samsung 製の Android 16+ 端末で DexKit／契約検証により判定する。 */
    private fun reviewedFirmware(): Boolean =
        Build.VERSION.SDK_INT >= 36 && Build.MANUFACTURER.equals("samsung", ignoreCase = true)
}
