package net.ryuya_dev.galaxycamera

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.PendingOldHooks
import dev.ryuya.xposedkit.ProcessGuards
import net.ryuya_dev.galaxycamera.compat.HookFeature
import net.ryuya_dev.galaxycamera.compat.DexRuntimeCache
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.startup.FirstUnlockGate
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean

class HookEntry : XposedModule() {
    private val firstUnlock = FirstUnlockGate()
    private val pendingOldHooks = PendingOldHooks { error ->
        ModernHook.log("Old hook cleanup failed: ${error.javaClass.simpleName}")
    }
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
        if (!ProcessGuards.isEligibleAppProcess(packageName = name, processName = process, isFirstPackage = true) ||
            !CameraHostPolicy.allowsProcess(name, process) ||
            !CameraHostPolicy.allowsPackageOnSdk(Build.VERSION.SDK_INT, name)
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
        MainThreadReload.retire(main) handOff@{
            val current = runtime
            if (current == null) {
                val pending = reconnectState ?: return@handOff false
                if (!ModernHook.tryRetire {
                    param.setSavedInstanceState(pending)
                    true
                }) return@handOff false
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
            firstUnlock.cancel()
            pendingOldHooks.unhookAll()
            DexSymbols.cancelPendingPreparation()
            reconnectState = null
            DexRuntimeCache.retire()
            ModernHook.retireDeoptSession()
            true
        }

    override fun onHotReloaded(param: HotReloadedParam) {
        pendingOldHooks.track(param.oldHookHandles)
        var queued = false
        try {
            val saved = requireNotNull(param.savedInstanceState as? Array<*>)
            val context = requireNotNull(saved.getOrNull(0) as? Context)
            val loader = requireNotNull(saved.getOrNull(1) as? ClassLoader)
            check(CameraHostPolicy.allowsProcess(context.packageName, param.processName))
            onModuleLoaded(param)
            // 同じ引き継ぎ情報でも予約ごとに異なる参照を持たせる。
            val state = arrayOf(context, loader)
            reconnectState = state
            fun current() = reconnectState === state && !ModernHook.isRetired
            fun reconnect() {
                if (!current()) return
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
                    if (reconnectState === state) reconnectState = null
                }
            }
            val result = MainThreadReload.reconnect(main, ::current) {
                try {
                    pendingOldHooks.unhookAfter {
                        DexSymbols.whenPrepared(context, requireProof = true, action = ::reconnect)
                    }
                    if (current()) ModernHook.log("Camera hot reload waiting for host bindings")
                } catch (error: Throwable) {
                    ModernHook.log("Camera hot reload preparation failed: $error")
                }
            }
            queued = result != MainThreadReload.Reconnect.REJECTED
            if (result != MainThreadReload.Reconnect.COMPLETED) ModernHook.log("Camera reconnect: $result")
        } finally {
            if (!queued) pendingOldHooks.unhookAll()
        }
    }

    private fun install(context: Context, loader: ClassLoader): Boolean {
        val current = HostRuntime(context, loader)
        runtime = current
        try {
            val reviewed = reviewedFirmware()
            val name = context.packageName
            val features = DexSymbols.provenFeatures(loader)
            val resumeContract = name == ConfigProvider.CAMERA && DexSymbols.provesCameraResumeObserver(loader)
            // 検索直後に準備が完了する場合を見落とさないよう、検索前の状態を使う。
            val shutterPreparedBeforeLookup = DexSymbols.isPrepared()
            val shutter = if (name == ConfigProvider.CAMERA) DexSymbols.shutterMenu(loader) else null
            val supported =
                CameraHostPolicy.isSupportedConfiguration(
                    sdkInt = Build.VERSION.SDK_INT,
                    reviewed = reviewed,
                    fullContract = features.isNotEmpty(),
                    resumeContract = resumeContract,
                    hasShutterMenu = shutter != null,
                    packageName = name,
                )
            if (!supported) {
                current.report("UNSUPPORTED: device / firmware")
                return false
            }
            if (!current.guard.allowed()) {
                current.ready()
                return false
            }
            if (!CrashGuard.beginStartupAttempt(context)) {
                current.report("BLOCKED: crash protection")
                return false
            }
            val deoptSession = ModernHook.beginDeoptSession(loader, "camera_${context.packageName}")

            fun installShutterMenu(binding: DexSymbols.ShutterMenu): Boolean =
                runCatching {
                    CameraShutterSoundMenu.install(
                        loader = loader,
                        binding = binding,
                        enabled = { current.enabled(ConfigProvider.SHUTTER_MENU) },
                        onArm = { current.guard.arm() },
                    )
                }.onFailure {
                    ModernHook.log("Shutter sound setting unavailable: " + it.javaClass.simpleName)
                }.isSuccess

            val shutterInstalled = shutter != null && installShutterMenu(shutter)

            fun finishInstallation(installed: Boolean): Boolean {
                if (installed) {
                    if (name == ConfigProvider.CAMERA && !shutterInstalled && !shutterPreparedBeforeLookup) {
                        // 登録中に同期実行された場合は、直後の初回解析にまとめる。
                        var runningSync = true
                        val deferredShutter = DeferredShutterMenu.schedule(
                            register = { onReady ->
                                DexSymbols.whenPrepared(context, requireProof = true, action = onReady)
                            },
                            isActive = { runtime === current && !current.isRetired && !ModernHook.isRetired },
                            resolve = { DexSymbols.shutterMenu(loader) },
                            install = { binding ->
                                if (installShutterMenu(binding) && !runningSync) deoptSession.scheduleCallGraph(context)
                            },
                        )
                        runningSync = false
                        current.onRetire { deferredShutter.cancel() }
                    }
                    deoptSession.scheduleCallGraph(context)
                } else {
                    ModernHook.retireDeoptSession()
                }
                // 非対応と判定して正常に終了した場合も、未完了の起動試行として残さない。
                CrashGuard.markStartupHealthy(context)
                return installed
            }

            if (name == ConfigProvider.SMART_CAPTURE) {
                return finishInstallation(SmartCaptureShutter17(current).install())
            }
            val version = context.packageManager.getPackageInfo(name, 0).versionName
            val knownCamera = reviewed && DexSymbols.isReviewedHost() && version == "17.0.00.43"
            when {
                Build.VERSION.SDK_INT == 37 && name == ConfigProvider.CAMERA &&
                    (knownCamera || features.isNotEmpty()) -> {
                    val installed = CameraHooks17(current).install(knownCamera, features, resumeContract || knownCamera)
                    if (!installed && !shutterInstalled) current.report("UNSUPPORTED: camera contracts")
                    return finishInstallation(installed || shutterInstalled)
                }
                resumeContract -> {
                    val camera = loader.loadClass("com.sec.android.app.camera.Camera")
                    CameraResumeReceivers(current).install(camera)
                    current.report(if (shutterInstalled) "LIMITED: camera startup and shutter sound setting"
                        else "LIMITED: camera startup optimization")
                }
                shutterInstalled -> current.report("LIMITED: shutter sound setting")
                name == ConfigProvider.ASSISTANT &&
                    ((DexSymbols.isReviewedHost() && version == "5.0.00.7") || HookFeature.ASSISTANT in features) ->
                    return finishInstallation(ModernHook.registerFeature("assistant") { AssistantUi17(current).install() })
                name == ConfigProvider.EXPERT &&
                    ((DexSymbols.isReviewedHost() && version == "6.0.02.8") || HookFeature.RAW_ANIMATION in features) ->
                    return finishInstallation(ModernHook.registerFeature("raw") { ExpertRawHooks17(current).install() })
                name == ConfigProvider.SYSTEM_UI && (DexSymbols.isReviewedHost() || HookFeature.QUICK_PANEL in features) ->
                    return finishInstallation(ModernHook.registerFeature("panel") { QuickPanelLight17(current).install() })
                name !in ConfigProvider.HOSTS.orEmpty() -> Camera2Unlock17(current).install()
                else -> {
                    current.report("UNSUPPORTED: application version $version")
                    return finishInstallation(false)
                }
            }
            return finishInstallation(true)
        } catch (error: Throwable) {
            ModernHook.retireDeoptSession()
            current.fail(error)
            throw error
        }
    }

    /** メーカー名・ビルド番号縛りは廃止し、Android 16+ で対象パッケージ・クラス契約の一致により判定する。 */
    private fun reviewedFirmware(): Boolean = CameraHostPolicy.isReviewedSdk(Build.VERSION.SDK_INT)
}

/** 準備完了通知が重複しても、有効な世代にだけ一度登録する。 */
internal object DeferredShutterMenu {
    fun <T> schedule(
        register: (onReady: () -> Unit) -> CancelHandle,
        isActive: () -> Boolean,
        resolve: () -> T?,
        install: (T) -> Unit,
    ): CancelHandle {
        val finished = AtomicBoolean(false)
        val pending = register onReady@{
            if (finished.get() || !isActive()) return@onReady
            val binding = resolve() ?: return@onReady
            if (finished.compareAndSet(false, true)) install(binding)
        }
        return CancelHandle {
            finished.set(true)
            pending.cancel()
        }
    }
}

/**
 * メーカー名に依存せず SDK バージョンと対象パッケージ・クラス契約のみで動作可否を判定するポリシー。
 */
internal object CameraHostPolicy {
    const val RECORDER_PROCESS = "${ConfigProvider.SMART_CAPTURE}:screenrecorder"

    /** Samsung Capture の画面録画だけがメイン以外のプロセスで動作する。 */
    fun allowsProcess(packageName: String, processName: String?): Boolean =
        processName == packageName ||
            (packageName == ConfigProvider.SMART_CAPTURE && processName == RECORDER_PROCESS)

    /** 指定 SDK において対象パッケージをフック対象に含めるか判定する。 */
    fun allowsPackageOnSdk(sdkInt: Int, packageName: String): Boolean =
        sdkInt >= 37 || (sdkInt in 35..36 &&
            (packageName == ConfigProvider.CAMERA || packageName == ConfigProvider.SMART_CAPTURE))

    /** 既定レビュー済み SDK 範囲（Android 16+）かを判定する。 */
    fun isReviewedSdk(sdkInt: Int): Boolean = sdkInt >= 36

    /** SDK バージョンと契約検証結果からサポート可否を判定する。 */
    fun isSupportedConfiguration(
        sdkInt: Int,
        reviewed: Boolean,
        fullContract: Boolean,
        resumeContract: Boolean,
        hasShutterMenu: Boolean,
        packageName: String? = null,
    ): Boolean =
        when {
            packageName == ConfigProvider.SMART_CAPTURE -> sdkInt >= 35
            sdkInt in 35..36 -> resumeContract || hasShutterMenu
            sdkInt >= 37 -> reviewed || fullContract || resumeContract || hasShutterMenu
            else -> false
        }
}
