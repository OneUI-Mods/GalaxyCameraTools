package net.ryuya_dev.galaxycamera.compat

import net.ryuya_dev.galaxycamera.ModernHook
import org.luckypray.dexkit.query.enums.StringMatchType

/**
 * GalaxyCameraTools の合成クラス・ラムダ（PhotoMakerBase$6, Expert RAW ProPresenter ラムダ等）を
 * 機能ごとに DexKit で解決し DexRuntimeCache へ永続保存するリゾルバー。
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

    /** 機能: camera-preview-callback-v1 (SamsungCamera.apk) */
    fun resolvePreviewCallback(): PreviewCallbackBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "camera-preview-callback-v1") { bridge ->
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
        }.onFailure {
            ModernHook.log("CAMERA_PREVIEW_CALLBACK_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}")
        }.getOrNull() ?: return null

        return PreviewCallbackBindings(callbackClass = map["callback"])
    }

    /** 機能: expertraw-pro-v1 (Expert RAW APK) */
    fun resolveExpertRawPro(): ExpertRawProBindings? {
        val apk = DexRuntimeCache.hostApkPath() ?: return null
        val map = runCatching {
            DexRuntimeCache.query(apk, "expertraw-pro-v1") { bridge ->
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
        }.onFailure {
            ModernHook.log("EXPERTRAW_PRO_DEXKIT_UNAVAILABLE ${it.javaClass.simpleName}")
        }.getOrNull() ?: return null

        return ExpertRawProBindings(
            settingConsumerLambda = map["lambda"],
            proSettingListenerClass = map["listener"],
        )
    }
}
