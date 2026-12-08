package net.ryuya_dev.galaxycamera.compat

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import net.ryuya_dev.galaxycamera.BackgroundExecutors
import net.ryuya_dev.galaxycamera.ModernHook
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
