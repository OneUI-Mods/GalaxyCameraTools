package net.ryuya_dev.galaxycamera

import android.content.res.Resources
import android.os.Bundle
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.EnumSet
import net.ryuya_dev.galaxycamera.MacroModePolicy.MACRO_SLOT_COMMAND_NAME
import net.ryuya_dev.galaxycamera.MacroModePolicy.MACRO_SLOT_MODE_ID
import net.ryuya_dev.galaxycamera.MacroModePolicy.PHOTO_COMMAND_NAME
import net.ryuya_dev.galaxycamera.MacroModePolicy.PHOTO_MODE_ID
import net.ryuya_dev.galaxycamera.compat.CameraDexResolvers
import net.ryuya_dev.galaxycamera.compat.DexSymbols

/** 背面の未使用コマンドを写真エンジンに接続する。状態はホストの世代ごとに持つ。 */
internal class MacroMode17(private val rt: HostRuntime) {
    @Volatile private var active = false
    @Volatile private var installed = false
    private val handles = mutableListOf<ModernHook.Handle>()

    private fun enabled() = installed && rt.enabled(ConfigProvider.MACRO_MODE)

    fun isActive(): Boolean {
        if (active && !enabled()) active = false
        return active
    }

    fun install(): Boolean {
        runCatching {
            if (!UltraTeleDeviceSupport.isSupported(rt.context)) return false
            val version = rt.context.packageManager.getPackageInfo(ConfigProvider.CAMERA, 0).versionName
            val symbols = CameraDexResolvers.resolveMacroMode(reviewed = version == "17.0.00.43")
                ?: return false
            val hooks = Hooks(symbols)
            hooks.install()
            installed = true
            rt.onRetire {
                installed = false
                active = false
                hooks.restore()
                removeHooks()
            }
            rt.onChanged { hooks.refresh() }
            // 再接続ではカメラの生成通知が既に終わっていることがある。
            rt.main.post { hooks.refresh() }
        }.onFailure { error ->
            installed = false
            removeHooks()
            ModernHook.log("Macro installation failed: $error")
        }
        return installed
    }

    private fun removeHooks() {
        for (handle in handles.asReversed()) {
            runCatching { handle.unhook() }.onFailure { ModernHook.log("Macro hook cleanup failed: $it") }
        }
        handles.clear()
    }

    private fun type(name: String) = DexSymbols.findClass(name, false, rt.loader)

    private fun hook(
        method: Method,
        before: ((ModernHook.Param) -> Unit)? = null,
        after: ((ModernHook.Param) -> Unit)? = null,
    ) {
        handles += ModernHook.hookMethod(method, object : ModernHook.Callback() {
            override fun beforeHookedMethod(param: ModernHook.Param) {
                before?.invoke(param)
            }

            override fun afterHookedMethod(param: ModernHook.Param) {
                after?.invoke(param)
            }
        })
    }

    private data class Labels(val title: Int, val description: Int, val strings: Resources)
    private data class Replacement(val original: Any?, val injected: Map<String, Any>)
    private class MacroZoomReset(var applied: Boolean = false)

    private inner class Hooks(private val symbols: Map<String, String>) {
        private fun owner(key: String) = type(symbols.getValue(key))
        private val camera = type("com.sec.android.app.camera.Camera")
        private val recovery = owner("recoveryManagerClass")
        private val settings = owner("cameraSettingsClass")
        private val settingsKeyClass = owner("cameraSettingsKeyClass")
        private val zoomValueKey = checkNotNull(Reflect.value(settingsKeyClass, "ZOOM_VALUE"))
        private val setSettingValue = settings.getDeclaredMethod(
            symbols.getValue("setCameraSettingValueMethod"), Integer.TYPE, settingsKeyClass,
        ).apply { isAccessible = true }
        private val resettingMacroZoom = ThreadLocal<MacroZoomReset>()
        private val provider = owner("shootingModeProviderClass")
        private val command = owner("commandIdClass")
        private val slot = checkNotNull(Reflect.value(command, MACRO_SLOT_COMMAND_NAME))
        private val photo = checkNotNull(Reflect.value(command, PHOTO_COMMAND_NAME))
        private val featureKey = owner("featureKeyClass")
        private val slotKey = checkNotNull(Reflect.get(featureKey, MACRO_SLOT_COMMAND_NAME))
        private val getter = owner("featureGetterClass")
        private val getFeature = getter.getDeclaredMethod(symbols.getValue("featureGetterMethod"), featureKey)
        private val resource = owner("resourceMapClass").getDeclaredMethod("a", command)
        private val commandFeatures = type("te.f1")
        private val modeRegistry = type("te.l0")
        private val providerMode = intField(provider, "h")
        private val settingsMode = intField(settings, "p")
        private val cameraProvider = Reflect.field(camera, "r")!!
        private val providerSettings = Reflect.field(provider, "d")!!
        private val recoveryProvider = Reflect.field(recovery, "d")!!
        private val recoveryReady = Reflect.field(recovery, "h")!!
        private val executor = owner("commandExecutorClass")
        private val targetCommand = Reflect.field(executor, "c")!!
        private val presenter = owner("shootingModeListPresenterClass")
        private val selected = Reflect.field(presenter, "f")!!
        private val view = Reflect.field(presenter, "b")!!
        private val started = Reflect.field(presenter, "e")!!
        private val initialMode = view.type.getMethod("setInitialShootingMode", command)
        private val selectMode = view.type.getMethod("setSelectedShootingMode", command)
        private val facing = settings.getDeclaredMethod("f")
        @Volatile private var factoryEntry: Replacement? = null
        @Volatile private var labels: Labels? = null
        private var restoreIcon: (() -> Unit)? = null
        private var cacheEnabled = false
        private var commandHookInstalled = false

        private fun intField(owner: Class<*>, name: String): Field =
            Reflect.field(owner, name)!!.also { check(it.type == Integer.TYPE) }

        fun install() {
            check(cameraProvider.type == provider && recoveryProvider.type == provider)
            check(providerSettings.type == settings && selected.type == command)
            check(recoveryReady.type == Boolean::class.javaPrimitiveType && facing.returnType == Integer.TYPE)
            installTransitions()
            installPhotoControls()
            installResources()
            hook(camera.getDeclaredMethod("onCreate", Bundle::class.java), before = { refresh(cameraCreated = true) })
            hook(type("e5.f").getDeclaredMethod("c1", String::class.java), after = { call ->
                if (call.args[0] == MACRO_SLOT_COMMAND_NAME && enabled() && !call.hasThrowable()) {
                    val entry = Replacement(call.getResult(), MacroModePolicy.buildMacroFeatureMap())
                    factoryEntry = entry
                    call.setResult(entry.injected)
                }
            })
            hook(getFeature, after = { call ->
                if (call.args[0] !== slotKey || call.hasThrowable()) return@hook
                val entry = factoryEntry
                if (enabled()) {
                    call.setResult(MacroModePolicy.buildMacroFeatureMap())
                } else if (entry != null && call.getResult() === entry.injected) {
                    call.setResult(entry.original)
                }
            })
        }

        /** 純正の初期化が済むまで、機能表やアイコンの静的初期化を誘発しない。 */
        fun refresh(cameraCreated: Boolean = false) {
            val enable = enabled()
            if (!enable) active = false
            if (!enable && !cacheEnabled && factoryEntry == null) return
            if (enable && cacheEnabled && labels != null) return
            runCatching {
                if (!cameraCreated && Reflect.get(getter, "b") == null) return
                if (!enable) {
                    restore()
                    return
                }
                rt.guard.arm()
                if (!commandHookInstalled) {
                    hook(commandFeatures.getDeclaredMethod("b", command), before = { call ->
                        if (call.args[0] === slot && enabled()) call.setResult(MacroModePolicy.buildMacroFeatureMap())
                    })
                    commandHookInstalled = true
                }
                if (!cacheEnabled) {
                    updateRegistry()
                    cacheEnabled = true
                }
                updateResources()
            }.onFailure { ModernHook.log("Macro cache refresh failed: $it") }
        }

        @Suppress("UNCHECKED_CAST")
        private fun updateRegistry() {
            val features = Reflect.get(commandFeatures, "f") as MutableMap<Any, Any?>
            features[slot] = getFeature.invoke(null, slotKey)
            // 純正のロック下で、前面・背面のモード一覧を同じ定義から再計算する。
            modeRegistry.getDeclaredMethod("v").invoke(null)
        }

        fun restore() {
            labels = null
            runCatching { restoreIcon?.invoke() }
                .onFailure { ModernHook.log("Macro icon restore failed: $it") }
            restoreIcon = null
            val entry = factoryEntry
            if (entry != null) {
                runCatching {
                    val singleton = checkNotNull(Reflect.get(getter, "b"))
                    val source = checkNotNull(Reflect.get(singleton, "a"))
                    @Suppress("UNCHECKED_CAST")
                    val features = Reflect.get(source, "k") as MutableMap<Any, Any?>
                    if (features[slotKey] === entry.injected) features[slotKey] = entry.original
                    factoryEntry = null
                }.onFailure { ModernHook.log("Macro feature restore failed: $it") }
            }
            if (cacheEnabled || entry != null) {
                runCatching { updateRegistry() }
                    .onFailure { ModernHook.log("Macro registry restore failed: $it") }
            }
            cacheEnabled = false
        }

        private fun updateResources() {
            val item = checkNotNull(resource.invoke(null, slot))
            val title = Reflect.call(item, "d") as Int
            val description = Reflect.call(item, "b") as Int
            check(title != 0 && description != 0 && title != description)
            val strings = rt.context.createPackageContext(BuildConfig.APPLICATION_ID, 0).resources
            labels = Labels(title, description, strings)
            val icon = listOf("camera_scene_focus_enhancer_on", "camera_focus_enhancer_on_light")
                .firstNotNullOfOrNull { name ->
                    rt.context.resources.getIdentifier(name, "drawable", ConfigProvider.CAMERA).takeIf { it != 0 }
                } ?: return
            val field = intField(item.javaClass, "b")
            val original = field.getInt(item)
            field.setInt(item, icon)
            restoreIcon = { if (field.getInt(item) == icon) field.setInt(item, original) }
        }

        private fun installResources() {
            for (name in listOf("getString", "getText")) {
                val method = Resources::class.java.getDeclaredMethod(name, Integer.TYPE)
                handles += ModernHook.aroundMethod(method) { chain ->
                    val current = labels ?: return@aroundMethod chain.proceed()
                    val id = chain.args[0] as Int
                    val replacement = when (id) {
                        current.title -> R.string.macro_mode_label
                        current.description -> R.string.macro_mode_description
                        else -> return@aroundMethod chain.proceed()
                    }
                    // 別パッケージの同じ数値の ID や、モジュール自身の読み出しは変更しない。
                    val resources = chain.thisObject as Resources
                    if (resources === current.strings || !enabled() ||
                        resources.getResourcePackageName(id) != ConfigProvider.CAMERA
                    ) return@aroundMethod chain.proceed()
                    current.strings.getString(replacement)
                }
            }
        }

        private fun installTransitions() {
            hook(executor.getDeclaredMethod(symbols.getValue("commandExecutorMethod")), before = { call ->
                if (!isActive() || targetCommand.get(call.thisObject) !== photo) return@hook
                // 写真の再選択はコマンド側でも省略されるので、ここで判定を外す。
                val commands = Reflect.get(call.thisObject!!, "b") ?: return@hook
                val receiver = Reflect.get(commands, "a") ?: return@hook
                val current = Reflect.get(receiver, "c") ?: return@hook
                if (provider.isInstance(current) && providerMode.getInt(current) == PHOTO_MODE_ID) {
                    invalidate(call, current)
                }
            }, after = ::finishChange)
            val change = camera.getDeclaredMethod(
                symbols.getValue("cameraChangeModeMethod"), Integer.TYPE, java.lang.Boolean.TYPE,
            )
            val resume = recovery.getDeclaredMethod(
                symbols.getValue("recoveryChangeModeMethod"), Integer.TYPE, java.lang.Boolean.TYPE,
            )
            check(change.returnType == java.lang.Boolean.TYPE && resume.returnType == Void.TYPE)
            hook(change, before = { changeMode(it, false) }, after = ::finishChange)
            hook(resume, before = { changeMode(it, true) }, after = ::finishChange)
            val setShootingMode = settings.getDeclaredMethod(
                symbols.getValue("setShootingModeMethod"), Integer.TYPE, java.lang.Boolean.TYPE,
            )
            // 設定値の書き込みがインライン化されてフックを通らないため、呼び出し元の最適化を解除する。
            ModernHook.deoptimize(setShootingMode)
            hook(setShootingMode, before = { call ->
                if (!isActive()) return@hook
                val currentFacing = facing.invoke(call.thisObject) as Int
                if (!MacroModePolicy.isRearPhoto(call.args[0] as Int, currentFacing, call.args[1] as Boolean)) {
                    active = false
                }
                // モード変更の通知より前に初期倍率を揃え、撮影中のズーム操作には介入しない。
                if (isActive()) {
                    call.setObjectExtra("macroZoomReset", true)
                    resettingMacroZoom.set(MacroZoomReset())
                }
            }, after = { call ->
                if (call.getObjectExtra("macroZoomReset") != true) return@hook
                val state = resettingMacroZoom.get()
                resettingMacroZoom.remove()
                if (!call.hasThrowable() && isActive() && state?.applied != true) {
                    setSettingValue.invoke(call.thisObject, MacroModePolicy.MACRO_INITIAL_ZOOM_LEVEL, zoomValueKey)
                    ModernHook.log("Macro initial zoom fallback: ${MacroModePolicy.MACRO_INITIAL_ZOOM_LEVEL}")
                }
            })
            hook(setSettingValue, before = { call ->
                val state = resettingMacroZoom.get() ?: return@hook
                if (!isActive() || call.args[1] !== zoomValueKey) return@hook
                (call.args[0] as? Int)?.let {
                    val level = MacroModePolicy.resolveInitialZoomLevel(it, true)
                    call.args[0] = level
                    state.applied = true
                    ModernHook.log("Macro initial zoom applied: $level")
                }
            })
            hook(presenter.getDeclaredMethod(
                symbols.getValue("onModeChangedMethod"), Integer.TYPE, Integer.TYPE, java.lang.Boolean.TYPE,
            ), after = { call ->
                if (call.hasThrowable() || !isActive()) return@hook
                if (!MacroModePolicy.isRearPhoto(call.args[0] as Int, call.args[1] as Int)) {
                    active = false
                    return@hook
                }
                val target = view.get(call.thisObject) ?: return@hook
                if (!started.getBoolean(call.thisObject)) initialMode.invoke(target, slot)
                selectMode.invoke(target, slot)
                selected.set(call.thisObject, slot)
            })
        }

        private fun changeMode(call: ModernHook.Param, recovering: Boolean) {
            val requested = call.args[0] as Int
            if (!enabled() || (!active && requested != MACRO_SLOT_MODE_ID)) return
            // 復旧待ちのときは純正が同じ引数で再試行する。実行時まで仮想 ID を保つ。
            if (recovering && !recoveryReady.getBoolean(call.thisObject)) return
            val field = if (recovering) recoveryProvider else cameraProvider
            val current = checkNotNull(field.get(call.thisObject))
            val transition = MacroModePolicy.resolveModeTransition(
                active, requested, providerMode.getInt(current), call.args[1] as Boolean,
            )
            if (transition.skipModeChange) {
                call.setResult(if (recovering) null else true)
                return
            }
            rt.guard.arm()
            if (transition.forceSessionRebuild) invalidate(call, current)
            call.setObjectExtra("wasMacro", active)
            active = transition.macroActive
            call.args[0] = transition.engineModeId
        }

        private fun invalidate(call: ModernHook.Param, current: Any) {
            val state = checkNotNull(providerSettings.get(current))
            val oldProvider = providerMode.getInt(current)
            val oldSettings = settingsMode.getInt(state)
            // コマンドが拒否・延期された場合も、未設定値を次の操作に持ち越さない。
            call.setObjectExtra("restoreIds", Runnable {
                if (providerMode.getInt(current) == Int.MIN_VALUE) providerMode.setInt(current, oldProvider)
                if (settingsMode.getInt(state) == Int.MIN_VALUE) settingsMode.setInt(state, oldSettings)
            })
            providerMode.setInt(current, Int.MIN_VALUE)
            settingsMode.setInt(state, Int.MIN_VALUE)
        }

        private fun finishChange(call: ModernHook.Param) {
            (call.getObjectExtra("restoreIds") as? Runnable)?.run()
            if (call.hasThrowable() || call.getResult() == false) {
                (call.getObjectExtra("wasMacro") as? Boolean)?.let { active = it && enabled() }
            }
        }

        private fun installPhotoControls() {
            val maximum = owner("zoomControllerClass").getDeclaredMethod(symbols.getValue("getMaxZoomMethod"), type("l9.x"))
            hook(maximum, after = { call ->
                if (!isActive() || call.hasThrowable()) return@hook
                val level = call.getResult() as? Int ?: return@hook
                call.setResult(MacroModePolicy.clampZoomLevel(level, true))
            })
            val zoomType = type("l9.x2")
            val commandArray = java.lang.reflect.Array.newInstance(command, 0).javaClass
            val buttons = owner("photoZoomControllerClass").getDeclaredMethod(
                symbols.getValue("setZoomPropertyMethod"), zoomType, EnumSet::class.java, commandArray,
            )
            hook(buttons, before = { call ->
                if (!isActive()) return@hook
                val original = call.args[2] as? Array<*> ?: return@hook
                call.args[2] = MacroModePolicy.filterZoomButtons(original)
            })
            installZoomShortcuts(zoomType)
            val photoFeature = owner("photoFeatureClass")
            for (name in listOf("r", "R")) {
                val support = photoFeature.getDeclaredMethod(name, Integer.TYPE)
                check(support.returnType == java.lang.Boolean.TYPE)
                hook(support, before = { if (isActive()) it.setResult(false) })
            }
        }

        /** 純正が下段ボタンとスライダーを構成する直前に、両方が参照する倍率一覧を補う。 */
        private fun installZoomShortcuts(zoomType: Class<*>) {
            val zoomList = type("v.c")
            val applyZoom = owner("shootingModeZoomControllerClass").getDeclaredMethod(
                symbols.getValue("applyZoomPropertyMethod"),
                zoomType, EnumSet::class.java, type("l9.a3"), zoomList, type("l9.w2"),
            )
            val addZoom = zoomList.getDeclaredMethod(
                symbols.getValue("zoomListAddMethod"), Integer.TYPE, command,
            ).apply { isAccessible = true }
            val entries = zoomList.declaredFields.single {
                !Modifier.isStatic(it.modifiers) && it.type == ArrayList::class.java
            }.apply { isAccessible = true }
            val button = type("w9.e")
            val level = intField(button, "b")
            val commands = MacroModePolicy.MACRO_EXTRA_ZOOM_BUTTONS.associate { (_, name) ->
                name to checkNotNull(Reflect.value(command, name))
            }
            hook(applyZoom, before = { call ->
                if (!isActive() || (call.args[0] as? Enum<*>)?.name != "LEVEL") return@hook
                val list = call.args[3] ?: return@hook
                val items = entries.get(list) as? ArrayList<*> ?: return@hook
                if (items.isEmpty() || !items.all(button::isInstance)) return@hook
                val missing = MacroModePolicy.missingMacroZoomButtons(items.map { level.getInt(it) })
                for ((zoom, name) in missing) {
                    addZoom.invoke(list, zoom, commands.getValue(name))
                }
                // 純正の追加処理は末尾に挿入するため、既存の 10 倍より後に付いた 5 倍も並べ直す。
                items.sortBy { level.getInt(it) }
            })
        }
    }
}
