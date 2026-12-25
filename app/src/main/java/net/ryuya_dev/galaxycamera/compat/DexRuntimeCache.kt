package net.ryuya_dev.galaxycamera.compat

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Process
import java.io.File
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
    private val scanWorker = BackgroundExecutors.serial("DexRuntimeScan", daemon = true)
    private val resolver = CameraDexResolvers.OffMainResolver<GenerationStore.Result>(scanWorker) {
        Looper.myLooper() === Looper.getMainLooper()
    }

    /** ネイティブ解析中はホスト側の入れ替えを見送る。 */
    internal fun canRetire(): Boolean = resolver.canRetire()

    internal fun retire() {
        resolver.retire()
        scanWorker.shutdownNow()
        hostContext = null
        moduleInfo = null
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
        val context = hostContext ?: return null
        val result = resolver.resolve(
            key = "$apk|$rule",
            peekCached = {
                runCatching {
                    val response = callUnstable(context, uri, "feature_peek", context.packageName, request(apk, rule))
                    response?.getByteArray("snapshot")?.let(GenerationStore::decodeOrCorrupt)
                }.getOrNull()
            },
            scanAndStore = {
                runCatching { query(context, apk, rule, block) }.getOrNull()
            },
        )
        return result?.takeIf { it.state == "ready" }?.bindings
    }

    private val uri by lazy { Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready") }

    private fun request(apk: String, rule: String) = Bundle().apply {
        putString("apk", apk)
        putString("rule", rule)
    }

    /** 取得したクレームは保存完了時にだけ消費し、失敗したときは必ず解放を試みる。 */
    private fun query(
        context: Context,
        apk: String,
        rule: String,
        block: (DexKitBridge) -> Map<String, String?>,
    ): GenerationStore.Result? {
        val request = request(apk, rule)
        val start =
            checkNotNull(
                callUnstable(context, uri, "feature_begin", context.packageName, request)
            )
        val token = start.getString("token")
        if (token == null) {
            val cached = GenerationStore.decodeOrCorrupt(start.getByteArray("snapshot") ?: return null)
            return cached.takeIf { it.state == "ready" || it.state == "failed" || it.state == "corrupt" }
        }
        request.putString("token", token)
        var committed = false
        try {
            val explored = try {
                loadNative()
                DexKitBridge.create(apk).use { bridge ->
                    bridge.setThreadNum(2)
                    GenerationStore.Result("ready", block(bridge))
                }
            } catch (_: Exception) {
                GenerationStore.Result("failed")
            } catch (_: LinkageError) {
                return null
            }
            val bytes = GenerationStore.encode(explored)
            check(bytes.size <= 512 * 1024) { "Feature result too large" }
            request.putByteArray("snapshot", bytes)
            val saved = callUnstable(context, uri, "feature_finish", context.packageName, request)
            committed = saved?.getBoolean("saved") == true
            return explored.takeIf { committed }
        } finally {
            if (!committed) runCatching {
                request.remove("snapshot")
                callUnstable(context, uri, "feature_release", context.packageName, request)
            }
        }
    }

    fun list(values: Map<String, String?>, key: String): List<String> =
        (0 until (values["$key.count"]?.toInt() ?: 0)).map { checkNotNull(values["$key.$it"]) }

    fun putList(values: MutableMap<String, String?>, key: String, list: List<String>) {
        values["$key.count"] = list.size.toString()
        list.forEachIndexed { index, value -> values["$key.$index"] = value }
    }
}
