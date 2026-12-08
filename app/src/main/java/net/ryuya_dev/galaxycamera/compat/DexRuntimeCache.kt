package net.ryuya_dev.galaxycamera.compat

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Process
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import net.ryuya_dev.galaxycamera.BackgroundExecutors
import org.luckypray.dexkit.DexKitBridge

/**
 * 機能別 DexKit 解析結果のインメモリ＋永続キャッシュ。
 *
 * - ヒット時はインメモリキャッシュまたは永続キャッシュから即座に返却し、`libdexkit.so` をロードしない。
 * - キャッシュミス時はホストのメインスレッドで同期スキャンを行わず、専用バックグラウンドワーカーへ逃がす。
 * - プロバイダ通信には不安定クライアント (`acquireUnstableContentProviderClient`) を使用する。
 */
object DexRuntimeCache {
    @Volatile private var hostContext: Context? = null
    @Volatile private var moduleInfo: ApplicationInfo? = null
    @Volatile private var nativeLoaded = false
    private val memoryCache = ConcurrentHashMap<String, GenerationStore.Result>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val scanWorker: Executor by lazy {
        BackgroundExecutors.serial("DexRuntimeScan", daemon = true)
    }

    /** モジュールの [ApplicationInfo] を登録する。 */
    fun configureModule(info: ApplicationInfo) {
        moduleInfo = info
    }

    /** ホストプロセスの [Context] を登録する。 */
    fun configure(context: Context) {
        hostContext = context
    }

    /** ホストプロセスの APK パスを返す。 */
    fun hostApkPath(): String? = hostContext?.applicationInfo?.sourceDir

    /** 不安定プロバイダクライアント経由で安全に `call` を実行する。 */
    internal fun callUnstable(
        context: Context,
        uri: Uri,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? {
        val client = context.contentResolver.acquireUnstableContentProviderClient(uri) ?: return null
        return try {
            client.call(method, arg, extras)
        } finally {
            client.close()
        }
    }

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

    /**
     * メインスレッドをブロックしないキャッシュ参照＋非同期ウォームアップ。
     *
     * - インメモリキャッシュまたは永続キャッシュにヒットした場合は同期で結果を返す。
     * - キャッシュミス時はメインスレッド上で [block] を同期実行せず、
     *   バックグラウンド専用ワーカーで探索・保存をスケジュールして null を返す。
     */
    fun queryOffMain(
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): Map<String, String?>? {
        val cacheKey = "$apk|$rule"
        memoryCache[cacheKey]?.let { cached ->
            return if (cached.state == "ready") cached.bindings else null
        }
        val context = hostContext ?: return null
        val uri = Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready")
        val request =
            Bundle().apply {
                putString("apk", apk)
                putString("rule", rule)
            }
        val peeked =
            runCatching {
                callUnstable(context, uri, "feature_peek", context.packageName, request)
            }.getOrNull()
        val existingBytes = peeked?.getByteArray("snapshot")
        if (existingBytes != null) {
            val decoded = GenerationStore.decode(existingBytes)
            memoryCache[cacheKey] = decoded
            return if (decoded.state == "ready") decoded.bindings else null
        }
        val onMainThread =
            runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)
        if (onMainThread) {
            // メインスレッド上の初回キャッシュミスでは同期スキャンを行わずバックグラウンドへ逃がす。
            if (inFlight.add(cacheKey)) {
                scanWorker.execute {
                    try {
                        runCatching { query(apk, rule, block) }
                    } finally {
                        inFlight.remove(cacheKey)
                    }
                }
            }
            return null
        }
        return runCatching { query(apk, rule, block) }.getOrNull()
    }

    /** キャッシュを参照し、未解決時は現在のスレッドで [block] を実行して結果を永続化する。 */
    fun query(
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): Map<String, String?> {
        val cacheKey = "$apk|$rule"
        memoryCache[cacheKey]?.let { cached ->
            check(cached.state == "ready") { "Discovery unavailable for this version: ${cached.state}" }
            return cached.bindings
        }
        val context = checkNotNull(hostContext) { "Discovery cache not configured" }
        val uri = Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready")
        val request =
            Bundle().apply {
                putString("apk", apk)
                putString("rule", rule)
            }
        val start =
            checkNotNull(
                callUnstable(context, uri, "feature_begin", context.packageName, request)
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
                        // 一時的なネイティブロード失敗は永久固定せず、クレームを解放して回復可能にする。
                        request.putString("token", token)
                        runCatching {
                            callUnstable(context, uri, "feature_release", context.packageName, request)
                        }
                        throw IllegalStateException("Discovery unavailable for this version: native-unavailable")
                    }
                val bytes = GenerationStore.encode(explored)
                check(bytes.size <= 512 * 1024) { "Feature result too large" }
                request.putString("token", token)
                request.putByteArray("snapshot", bytes)
                val saved =
                    callUnstable(
                        context,
                        uri,
                        "feature_finish",
                        context.packageName,
                        request,
                    )
                check(saved?.getBoolean("saved") == true) { "Discovery claim changed" }
                explored
            }
        if (result.state == "ready" || result.state == "failed") {
            memoryCache[cacheKey] = result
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
