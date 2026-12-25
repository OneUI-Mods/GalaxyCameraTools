package net.ryuya_dev.galaxycamera.compat

import net.ryuya_dev.galaxycamera.BuildConfig
import android.content.*
import android.database.Cursor
import android.net.Uri
import android.os.*
import net.ryuya_dev.galaxycamera.BackgroundExecutors
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** モジュール管理下の固定ターゲットを解析しキャッシュするプロバイダ。外部から任意 APK やクエリは受け付けない。 */
class DexKitProvider : ContentProvider() {
    private val worker = BackgroundExecutors.serial("DexKitFirstStartup")
    private val cache = BindingCache(worker) {
        val host = requireNotNull(context)
        host.contentResolver.notifyChange(Uri.parse("content://${host.packageName}.dexkit/ready"), null)
    }
    private val discoveryStarts = AtomicInteger()

    // 初回要求までは、他のホストの解析を開始しない。
    override fun onCreate() = true

    private fun identity(pkg: String): Pair<String, List<File>>? =
        try {
            val c = context!!
            val info = c.packageManager.getApplicationInfo(pkg, 0)
            val version = c.packageManager.getPackageInfo(pkg, 0)
            val paths = (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).map(::File)
            val key =
                buildIdentityKey(
                    schema = DexKitConfig.SCHEMA,
                    moduleVersion = BuildConfig.VERSION_CODE.toLong(),
                    profileHash = DexKitConfig.PROFILE_HASH,
                    sdkInt = Build.VERSION.SDK_INT,
                    fingerprint = Build.FINGERPRINT,
                    packageName = pkg,
                    hostVersionCode = version.longVersionCode,
                    lastUpdateTime = version.lastUpdateTime,
                    apkEntries = paths.map { "${it.path}:${it.length()}:${it.lastModified()}" },
                )
            key to paths
        } catch (_: Exception) {
            null
        }

    private fun request(pkg: String): BindingCache.Snapshot? {
        val sdk = Build.VERSION.SDK_INT
        if (pkg !in DexKitConfig.PROFILE_PACKAGES[sdk].orEmpty()) {
            return BindingCache.Snapshot("", "unsupported", 0, null)
        }
        val (generation, files) = identity(pkg) ?: return BindingCache.Snapshot("", "failed", 0, null)
        return cache.request(pkg, generation, files.map { it.path }) {
            val store = GenerationStore(File(requireNotNull(context).filesDir, "dexkit-bindings/$pkg"))
            val result = store.readExisting(generation) ?: store.readOrExplore(generation) {
                discoveryStarts.incrementAndGet()
                // 旧 OS はカメラの起動処理だけを専用の条件で照合する。
                if (sdk in 35..36) DexKitEngine.exploreCameraStartup(files.first())
                else DexKitEngine.explore(files.first(), DexKitConfig.loadProfile(sdk, pkg))
            }
            store.pruneExcept(setOf(GenerationStore.digest(generation)))
            result
        }
    }

    private fun clearAllCaches() {
        cache.reset {
            val root = requireNotNull(context).filesDir
            for (dirName in listOf("dexkit-bindings", "dexkit-features")) {
                for (pkg in DexKitConfig.TARGETS) GenerationStore(File(root, "$dirName/$pkg")).clear()
            }
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        val own = uid == context!!.applicationInfo.uid
        if (method == "reset") {
            require(own) { "Reset caller unavailable" }
            clearAllCaches()
            return Bundle.EMPTY
        }
        if (method == "status") {
            require(own || uid == 2000 || uid == 0) { "Status caller unavailable" }
            DexKitConfig.PROFILE_PACKAGES[Build.VERSION.SDK_INT].orEmpty().forEach { request(it) }
            val (busy, results) = cache.status()
            return Bundle().apply {
                putString("state", if (busy) "preparing" else "idle")
                putInt("completed", results.size)
                putInt("discoveryStarts", discoveryStarts.get())
                for ((pkg, value) in results) {
                    putString(pkg, value.state)
                    putInt("$pkg.unresolved", value.unresolved)
                }
            }
        }
        require(
            method in setOf("bindings", "feature_peek", "feature_begin", "feature_finish", "feature_release") &&
                arg != null &&
                (own || arg in DexKitConfig.HOSTS),
        ) {
            "Unsupported request"
        }
        require(own || context!!.packageManager.getPackagesForUid(uid).orEmpty().contains(arg)) {
            "Host UID mismatch"
        }
        if (method.startsWith("feature_")) {
            return cache.feature { feature(method, arg, checkNotNull(extras)) } ?: Bundle.EMPTY
        }
        // 各ホストのフックは自 APK とその split だけを参照する。設定連携先の解析は待たない。
        val snapshot = request(arg)
        return Bundle().apply {
            putInt("moduleVersion", BuildConfig.VERSION_CODE)
            putBoolean("ready", snapshot != null)
            snapshot?.let {
                putString("state", it.state)
                putByteArray("snapshot", it.bytes)
            }
        }
    }

    /** 許可された機能プレフィックスかつインストール済みターゲット APK のみにキャッシュアクセスを許可する。 */
    private fun feature(method: String, host: String, request: Bundle): Bundle {
        val rule = checkNotNull(request.getString("rule"))
        require(rule.length <= 4096 && DexKitConfig.FEATURE_PREFIXES.any { rule.startsWith(it) }) {
            "Unrecognized feature rule"
        }
        val apk = checkNotNull(request.getString("apk"))
        val source = identity(host)
        require(host in DexKitConfig.TARGETS && source != null && source.second.any { it.path == apk }) {
            "Feature APK is not the installed host"
        }
        val store = GenerationStore(File(context!!.filesDir, "dexkit-features/$host"))
        val generation = source.first + "|feature=" + rule
        return Bundle().apply {
            when (method) {
                "feature_peek" -> {
                    val cached = store.readExisting(generation)
                    if (cached != null) {
                        val bytes = GenerationStore.encode(cached)
                        check(bytes.size <= 512 * 1024)
                        putByteArray("snapshot", bytes)
                    }
                }
                "feature_begin" -> {
                    val claim = store.beginExternal(generation)
                    claim.token?.let { putString("token", it) }
                    val bytes = GenerationStore.encode(claim.result)
                    check(bytes.size <= 512 * 1024)
                    putByteArray("snapshot", bytes)
                }
                "feature_release" -> {
                    putBoolean(
                        "released",
                        store.releaseExternal(generation, checkNotNull(request.getString("token"))),
                    )
                }
                else -> {
                    val bytes = checkNotNull(request.getByteArray("snapshot"))
                    require(bytes.size <= 512 * 1024)
                    val saved =
                        store.finishExternal(
                            generation,
                            checkNotNull(request.getString("token")),
                            GenerationStore.decode(bytes),
                        )
                    if (saved) {
                        store.pruneExcess(GenerationStore.digest(generation))
                    }
                    putBoolean("saved", saved)
                }
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = throw UnsupportedOperationException()

    companion object {
        /** 世代識別子キーを `|` 区切りで組み立てる。 */
        internal fun buildIdentityKey(
            schema: Int,
            moduleVersion: Long,
            profileHash: String,
            sdkInt: Int,
            fingerprint: String,
            packageName: String,
            hostVersionCode: Long,
            lastUpdateTime: Long,
            apkEntries: List<String>,
        ): String {
            val parts =
                buildList {
                    add(schema.toString())
                    add(moduleVersion.toString())
                    add(profileHash)
                    add(sdkInt.toString())
                    add(fingerprint)
                    add(packageName)
                    add(hostVersionCode.toString())
                    add(lastUpdateTime.toString())
                    addAll(apkEntries)
                }
            return parts.joinToString("|")
        }
    }
}
