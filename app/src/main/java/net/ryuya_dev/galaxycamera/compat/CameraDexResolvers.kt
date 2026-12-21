package net.ryuya_dev.galaxycamera.compat

import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import net.ryuya_dev.galaxycamera.BackgroundExecutors
import net.ryuya_dev.galaxycamera.MacroModePolicy
import net.ryuya_dev.galaxycamera.ModernHook
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.query.enums.StringMatchType

/**
 * GalaxyCameraTools の合成クラス・ラムダ（`PhotoMakerBase$6`, Expert RAW `ProPresenter` ラムダ等）を
 * 機能ごとに DexKit で解決し [DexRuntimeCache] へ永続保存するリゾルバー。
 *
 * インメモリキャッシュにより同一プロセス内の重複 Binder 呼び出しを解消し、
 * 初回キャッシュミス時はホストのメインスレッドで同期スキャンを行わずバックグラウンドへ逃がす。
 */
internal object CameraDexResolvers {
    /** Camera PreviewCallback 解決結果。 */
    data class PreviewCallbackBindings(
        val callbackClass: String?,
    )

    /** Expert RAW Pro モード解決結果。 */
    data class ExpertRawProBindings(
        val settingConsumerLambda: String?,
        val proSettingListenerClass: String?,
    )

    /**
     * ユニットテストからも検証可能なインメモリ＋オフメイン解決コントローラ。
     * メインスレッド上のキャッシュミス時は同期スキャンを行わずワーカーへ委譲する。
     */
    internal class OffMainResolver<T>(
        private val worker: Executor,
        private val isMainThread: () -> Boolean,
    ) {
        private val cache = ConcurrentHashMap<String, T>()
        private val inFlight = ConcurrentHashMap.newKeySet<String>()

        /**
         * インメモリキャッシュ → 永続キャッシュ（[peekCached]）の順に参照し、
         * ミス時はメインスレッドをブロックせず [worker] 上で [scanAndStore] を実行する。
         */
        fun resolve(
            key: String,
            peekCached: () -> T?,
            scanAndStore: () -> T?,
        ): T? {
            cache[key]?.let { return it }
            val cached = peekCached()
            if (cached != null) {
                cache[key] = cached
                return cached
            }
            if (isMainThread()) {
                if (inFlight.add(key)) {
                    worker.execute {
                        try {
                            scanAndStore()?.let { cache[key] = it }
                        } finally {
                            inFlight.remove(key)
                        }
                    }
                }
                return null
            }
            return scanAndStore()?.also { cache[key] = it }
        }

        /** キャッシュをクリアする（テスト用）。 */
        fun clear() {
            cache.clear()
            inFlight.clear()
        }
    }

    private val previewCallbackCache = ConcurrentHashMap<String, PreviewCallbackBindings>()
    private val expertRawProCache = ConcurrentHashMap<String, ExpertRawProBindings>()
    private val scheduledPreview = ConcurrentHashMap.newKeySet<String>()
    private val scheduledExpertRaw = ConcurrentHashMap.newKeySet<String>()
    private val fallbackWorker: Executor by lazy {
        BackgroundExecutors.serial("CameraDexResolver", daemon = true)
    }

    /** 17.0.00.43 の検証済みシンボル。異なる世代の探索結果とは混ぜない。 */
    private val reviewedMacroMode = mapOf(
        "commandIdClass" to "l9.j0",
        "featureKeyClass" to "e5.l",
        "featureGetterClass" to "e5.g",
        "featureGetterMethod" to "n",
        "resourceMapClass" to "bc.n",
        "commandExecutorClass" to "d8.a",
        "commandExecutorMethod" to "a",
        "shootingModeListPresenterClass" to "t9.j",
        "onModeChangedMethod" to "f",
        "zoomControllerClass" to "p8.n1",
        "getMaxZoomMethod" to "a",
        "photoZoomControllerClass" to "sd.l",
        "setZoomPropertyMethod" to "m",
        "shootingModeZoomControllerClass" to "cd.a",
        "applyZoomPropertyMethod" to "j",
        "zoomListAddMethod" to "a",
        "photoFeatureClass" to "gd.i",
        "cameraChangeModeMethod" to "x",
        "recoveryManagerClass" to "w7.v",
        "recoveryChangeModeMethod" to "a",
        "shootingModeProviderClass" to "com.sec.android.app.camera.shootingmode.d",
        "cameraSettingsClass" to "vc.j",
        "setShootingModeMethod" to "Z",
        "cameraSettingsKeyClass" to "l9.f0",
        "setCameraSettingValueMethod" to "a0",
    )

    internal fun macroBindings(
        cached: Map<String, String?>?,
        reviewed: Boolean,
    ): Map<String, String>? {
        if (cached != null && reviewedMacroMode.keys.all { !cached[it].isNullOrBlank() }) {
            return reviewedMacroMode.mapValues { (key, _) -> checkNotNull(cached[key]) }
        }
        return reviewedMacroMode.takeIf { reviewed }
    }

    fun resolveMacroMode(reviewed: Boolean = false): Map<String, String>? {
        val cached = DexRuntimeCache.hostApkPath()?.let { apk ->
            runCatching {
                DexRuntimeCache.queryOffMain(apk, DexKitConfig.MACRO_MODE_RULE, ::scanMacroMode)
            }.onFailure { ModernHook.log("Macro cache unavailable: $it") }.getOrNull()
        }
        return macroBindings(cached, reviewed)
    }

    private fun scanMacroMode(bridge: DexKitBridge): Map<String, String?> {
        val slotTypes = bridge.findField { matcher { name(MacroModePolicy.MACRO_SLOT_COMMAND_NAME) } }
            .filter { Modifier.isStatic(it.modifiers) && it.typeName == it.declaredClassName }
            .mapNotNull { it.declaredClass }
        fun ClassData.hasConstant(name: String) =
            fields.any { it.name == name && Modifier.isStatic(it.modifiers) && it.typeName == this.name }
        val command = slotTypes.singleOrNull {
            it.accessFlags and 0x4000 != 0 && it.hasConstant("BACK_CAMERA_ZOOM_WIDE")
        }?.name ?: return emptyMap()
        val feature = slotTypes.singleOrNull {
            it.name != command && it.hasConstant(MacroModePolicy.PHOTO_COMMAND_NAME)
        }?.name ?: return emptyMap()
        // 同じ型の引数を取る XML 読み出し処理と、EnumMap を参照する取得処理を区別する。
        val getter = bridge.findMethod {
            matcher {
                paramTypes(feature)
                returnType = "java.util.Map"
            }
        }.singleOrNull { method ->
            Modifier.isStatic(method.modifiers) && method.usingFields.any { it.field.typeName == "java.util.EnumMap" }
        }
        fun anchored(anchor: String, result: String, vararg params: String) =
            bridge.findMethod { matcher { usingStrings(anchor) } }.singleOrNull { method ->
                !Modifier.isStatic(method.modifiers) && method.returnTypeName == result &&
                    method.paramTypeNames == params.toList()
            }
        val resources = bridge.findClass { matcher { usingStrings("Cannot find resource ID: ") } }
            .singleOrNull { type ->
                type.fields.any { Modifier.isStatic(it.modifiers) && it.typeName == "java.util.EnumMap" } &&
                    type.methods.any {
                        Modifier.isStatic(it.modifiers) && it.name == "a" && it.paramTypeNames == listOf(command)
                    }
            }
        val launch = anchored("onLaunchShootingMode : shootingModeId=", "boolean")
        val presenter = bridge.findClass { matcher { usingStrings("ShootingModeListPresenter") } }
            .singleOrNull()?.methods?.singleOrNull {
                it.paramTypeNames == listOf("int", "int", "boolean") && it.returnTypeName == "void"
            }
        val maximum = anchored(
            "getMaxZoomLevel : maximum zoom level set because multi scan mode is running.", "int", "l9.x",
        )
        val buttons = bridge.findClass {
            matcher { usingStrings("PhotoZoomController", "refreshBackZoomProperty : NORMAL SupportedRemosaicCropZoomLevel=") }
        }.singleOrNull()?.methods?.singleOrNull {
            it.returnTypeName == "void" && it.paramTypeNames == listOf("l9.x2", "java.util.EnumSet", "$command[]")
        }
        val applyZoom = bridge.findClass { matcher { usingStrings("ShootingModeZoomController") } }
            .filter { Modifier.isAbstract(it.accessFlags) }
            .flatMap { it.methods }
            .singleOrNull {
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) &&
                    it.returnTypeName == "void" &&
                    it.paramTypeNames == listOf("l9.x2", "java.util.EnumSet", "l9.a3", "v.c", "l9.w2")
            }
        val addZoom = bridge.getClassData("v.c")?.methods?.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" &&
                it.paramTypeNames == listOf("int", command)
        }
        // スキャンモードも両フラグを参照するので、写真コマンドの読み出しも必要。
        fun readers(flagName: String) = bridge.findField { matcher { name(flagName) } }
            .flatMap { it.readers }.mapTo(mutableSetOf()) { it.declaredClassName }
        val photo = (readers("SUPPORT_JPEGR_PICTURE_FORMAT") intersect readers("SUPPORT_QUICK_SHUTTER"))
            .mapNotNull { bridge.getClassData(it) }
            .singleOrNull { type ->
                type.interfaces.any { it.name == "l9.n2" } && type.methods.any { method ->
                    method.usingFields.any {
                        it.field.declaredClassName == command && it.field.name == MacroModePolicy.PHOTO_COMMAND_NAME
                    }
                }
            }
        val change = anchored("changeShootingMode: shootingModeId=", "boolean", "int", "boolean")
            ?.takeIf { it.declaredClassName == "com.sec.android.app.camera.Camera" }
        val recovery = anchored("resumeCameraWithShootingModeInRecoveryMode", "void", "int", "boolean")
        val provider = bridge.getClassData("com.sec.android.app.camera.shootingmode.d")
            ?.takeIf { type -> type.fields.any { it.name == "h" && it.typeName == "int" && !Modifier.isStatic(it.modifiers) } }
        val settings = anchored("handleShootingModeNotifications : ", "void", "int", "boolean")
            ?: return emptyMap()
        val settingsKey = settings.usingFields
            .filter { it.field.name == "ZOOM_VALUE" && Modifier.isStatic(it.field.modifiers) }
            .map { it.field.declaredClassName }.distinct().singleOrNull() ?: return emptyMap()
        // モード切替では複数の設定に同じ書き込みメソッドを使うため、呼び出しの重複を除く。
        val setSettingValue = settings.invokes.filter {
            it.declaredClassName == settings.declaredClassName && !Modifier.isStatic(it.modifiers) &&
                it.returnTypeName == "void" && it.paramTypeNames == listOf("int", settingsKey)
        }.distinctBy { it.name }.singleOrNull()
        return mapOf(
            "commandIdClass" to command,
            "featureKeyClass" to feature,
            "featureGetterClass" to getter?.declaredClassName,
            "featureGetterMethod" to getter?.name,
            "resourceMapClass" to resources?.name,
            "commandExecutorClass" to launch?.declaredClassName,
            "commandExecutorMethod" to launch?.name,
            "shootingModeListPresenterClass" to presenter?.declaredClassName,
            "onModeChangedMethod" to presenter?.name,
            "zoomControllerClass" to maximum?.declaredClassName,
            "getMaxZoomMethod" to maximum?.name,
            "photoZoomControllerClass" to buttons?.declaredClassName,
            "setZoomPropertyMethod" to buttons?.name,
            "shootingModeZoomControllerClass" to applyZoom?.declaredClassName,
            "applyZoomPropertyMethod" to applyZoom?.name,
            "zoomListAddMethod" to addZoom?.name,
            "photoFeatureClass" to photo?.name,
            "cameraChangeModeMethod" to change?.name,
            "recoveryManagerClass" to recovery?.declaredClassName,
            "recoveryChangeModeMethod" to recovery?.name,
            "shootingModeProviderClass" to provider?.name,
            "cameraSettingsClass" to settings.declaredClassName,
            "setShootingModeMethod" to settings.name,
            "cameraSettingsKeyClass" to settingsKey,
            "setCameraSettingValueMethod" to setSettingValue?.name,
        )
    }

    /** 機能: `camera-preview-callback-v1` (SamsungCamera.apk) */
    fun resolvePreviewCallback(): PreviewCallbackBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        // CameraHooks17 と FlashFocus17 からの重複呼び出しはインメモリキャッシュで吸収する。
        previewCallbackCache[apk]?.let { return it }
        if (apk in scheduledPreview) return null
        val map =
            DexRuntimeCache.queryOffMain(apk, "camera-preview-callback-v1") { bridge ->
                val callback = bridge.findClass {
                    searchPackages("com.samsung.android.camera.core2.maker")
                    matcher {
                        className("com.samsung.android.camera.core2.maker.PhotoMakerBase\$", StringMatchType.StartsWith)
                        fields { add { name = "this\$0"; type = "com.samsung.android.camera.core2.maker.PhotoMakerBase" } }
                        methods {
                            add {
                                name = "onPreviewCaptureResult"
                                paramTypes(
                                    "android.hardware.camera2.TotalCaptureResult",
                                    "com.samsung.android.camera.core2.CamCapability",
                                )
                            }
                        }
                    }
                }.singleOrNull()?.name
                ModernHook.log("CAMERA_PREVIEW_CALLBACK_DEXKIT resolved=$callback")
                mapOf("callback" to callback)
            }
        if (map == null) {
            // 同一プロセス内での連続呼び出しが二重に Binder 照会しないよう一時マークする。
            if (scheduledPreview.add(apk)) {
                fallbackWorker.execute { scheduledPreview.remove(apk) }
            }
            return null
        }
        return PreviewCallbackBindings(callbackClass = map["callback"]).also {
            previewCallbackCache[apk] = it
        }
    }

    /** 機能: `expertraw-pro-v1` (Expert RAW APK) */
    fun resolveExpertRawPro(): ExpertRawProBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        expertRawProCache[apk]?.let { return it }
        if (apk in scheduledExpertRaw) return null
        val map =
            DexRuntimeCache.queryOffMain(apk, "expertraw-pro-v1") { bridge ->
                val base = "com.samsung.android.app.galaxyraw."
                val proPresenter = "${base}shootingmode.pro.ProPresenter"
                val settingKey = "${base}interfaces.CameraSettings\$Key"

                val consumerLambda = bridge.findMethod {
                    searchPackages("${base}shootingmode.pro")
                    matcher {
                        declaredClass = proPresenter
                        name("lambda\$initializeSettingChangeConsumerMap\$", StringMatchType.StartsWith)
                        paramTypes(settingKey, "int", "int")
                        invokeMethods { add { name = "handleLensTypeChanged" } }
                    }
                }.singleOrNull()?.name

                val listenerClass = bridge.findClass {
                    searchPackages("${base}shootingmode.pro")
                    matcher {
                        methods {
                            add {
                                name = "onCameraSettingChanged"
                                paramTypes(settingKey, "int", "int")
                            }
                        }
                    }
                }.singleOrNull { it.name != proPresenter }?.name

                ModernHook.log("EXPERTRAW_PRO_DEXKIT lambda=$consumerLambda listener=$listenerClass")
                mapOf(
                    "lambda" to consumerLambda,
                    "listener" to listenerClass,
                )
            }
        if (map == null) {
            if (scheduledExpertRaw.add(apk)) {
                fallbackWorker.execute { scheduledExpertRaw.remove(apk) }
            }
            return null
        }
        return ExpertRawProBindings(
            settingConsumerLambda = map["lambda"],
            proSettingListenerClass = map["listener"],
        ).also {
            expertRawProCache[apk] = it
        }
    }
}
