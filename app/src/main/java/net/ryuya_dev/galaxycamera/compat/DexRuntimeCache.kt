package net.ryuya_dev.galaxycamera.compat

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** 機能別 DexKit 解析結果の永続キャッシュ。ヒット時は libdexkit.so をロードしない。 */
object DexRuntimeCache {
    @Volatile private var hostContext: Context? = null
    @Volatile private var moduleInfo: ApplicationInfo? = null
    @Volatile private var nativeLoaded = false

    fun configureModule(info: ApplicationInfo) {
        moduleInfo = info
    }

    fun configure(context: Context) {
        hostContext = context
    }

    /** ホストプロセスの APK パスを返す。 */
    fun hostApkPath(): String? = hostContext?.applicationInfo?.sourceDir

    @Synchronized
    private fun loadNative() {
        if (nativeLoaded) return
        val info = moduleInfo
        if (info == null) {
            System.loadLibrary("dexkit")
        } else {
            val extracted = File(info.nativeLibraryDir, "libdexkit.so")
            if (extracted.isFile) {
                System.load(extracted.absolutePath)
            } else {
                val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
                val entry = ZipFile(info.sourceDir).use { zip ->
                    abis.map { "lib/$it/libdexkit.so" }.firstOrNull { name ->
                        zip.getEntry(name)?.method == ZipEntry.STORED
                    }
                }
                if (entry != null) System.load("${info.sourceDir}!/$entry")
                else System.loadLibrary("dexkit")
            }
        }
        nativeLoaded = true
    }

    fun query(
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): Map<String, String?> {
        val context = checkNotNull(hostContext) { "Discovery cache not configured" }
        val uri = android.net.Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready")
        val request =
            android.os.Bundle().apply {
                putString("apk", apk)
                putString("rule", rule)
            }
        val start =
            checkNotNull(
                context.contentResolver.call(uri, "feature_begin", context.packageName, request)
            )
        val token = start.getString("token")
        val result =
            if (token == null) {
                GenerationStore.decode(checkNotNull(start.getByteArray("snapshot")))
            } else {
                val explored =
                    try {
                        loadNative()
                        DexKitBridge.create(apk).use { bridge ->
                            bridge.setThreadNum(2)
                            GenerationStore.Result("ready", block(bridge))
                        }
                    } catch (_: Exception) {
                        GenerationStore.Result("failed")
                    } catch (_: LinkageError) {
                        GenerationStore.Result("native-unavailable")
                    }
                val bytes = GenerationStore.encode(explored)
                check(bytes.size <= 512 * 1024) { "Feature result too large" }
                request.putString("token", token)
                request.putByteArray("snapshot", bytes)
                val saved =
                    context.contentResolver.call(
                        uri,
                        "feature_finish",
                        context.packageName,
                        request,
                    )
                check(saved?.getBoolean("saved") == true) { "Discovery claim changed" }
                explored
            }
        check(result.state == "ready") { "Discovery unavailable for this version: ${result.state}" }
        return result.bindings
    }

    fun list(values: Map<String, String?>, key: String): List<String> =
        (0 until (values["$key.count"]?.toInt() ?: 0)).map { checkNotNull(values["$key.$it"]) }

    fun putList(values: MutableMap<String, String?>, key: String, list: List<String>) {
        values["$key.count"] = list.size.toString()
        list.forEachIndexed { index, value -> values["$key.$index"] = value }
    }
}
