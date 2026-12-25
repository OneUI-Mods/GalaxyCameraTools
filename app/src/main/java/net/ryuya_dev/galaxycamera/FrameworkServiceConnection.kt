package net.ryuya_dev.galaxycamera

import android.content.Context
import android.util.Log
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.atomic.AtomicBoolean

/** アプリ側で API 102 のサービスに接続する。フック設定と適用範囲の管理は従来の経路を使う。 */
object FrameworkServiceConnection {
    private const val TAG = "OneUIModsBinder"
    private val registered = AtomicBoolean()
    private val worker by lazy {
        BackgroundExecutors.serial("XposedServiceMetadata", daemon = true)
    }

    fun register(context: Context) {
        DexSymbols.configure(context)
        if (!registered.compareAndSet(false, true)) return
        val applicationId = context.packageName
        XposedServiceHelper.registerListener(
            object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    // Vector のプロバイダ呼び出し中に通知されるため、メタデータの取得を別スレッドに移してすぐに戻る。
                    worker.execute {
                        try {
                            val api = service.apiVersion
                            val framework = service.frameworkName
                            val version = service.frameworkVersionCode
                            Log.i(
                                TAG,
                                "CONNECTED $applicationId api=$api framework=$framework version=$version",
                            )
                        } catch (error: RuntimeException) {
                            Log.w(TAG, "METADATA_UNAVAILABLE $applicationId", error)
                        }
                    }
                }

                override fun onServiceDied(service: XposedService) {
                    Log.w(TAG, "DISCONNECTED $applicationId")
                }
            },
        )
    }
}
