package net.ryuya_dev.galaxycamera.compat

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.ryuya.xposedkit.CancelHandle
import net.ryuya_dev.galaxycamera.BuildConfig
import net.ryuya_dev.galaxycamera.ConfigurationRetries
import net.ryuya_dev.galaxycamera.requestConfigurationAccess
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.util.WeakHashMap

/** リフレクションは APK ごとの検証結果を参照し、フック内で DexKit や Binder を呼び出さない。 */
object DexSymbols {
    private data class Group(
        val paths: List<String>,
        val bindings: Map<String, String?>,
        val ambiguous: Boolean = false,
    ) {
        val classes =
            bindings.entries
                .filter { it.key.startsWith("C:") && it.value != null }
                .associate { it.value!! to it.key.removePrefix("C:") }
        val invocations =
            bindings.entries
                .filter { it.key.startsWith("M:") }
                .groupBy { entry ->
                    val key = entry.key
                    val params = key.substringAfter('(').removeSuffix(")")
                    key.substringBefore('(') +
                        "#" +
                        if (params.isEmpty()) 0 else params.count { it == ',' } + 1
                }
                .mapValues { (_, entries) -> entries.map { it.value }.distinct() }
        val members =
            buildMap<String, String> {
                for ((key, value) in bindings) {
                    if (value == null || (!key.startsWith("M:") && !key.startsWith("F:"))) continue
                    val owner = key.substring(2).substringBefore('#')
                    val actualOwner = bindings["C:$owner"] ?: owner
                    val legacy = key.substringAfter('#').substringBefore('(')
                    val suffix = if (key.startsWith("M:")) "(" + key.substringAfter('(') else ""
                    val actualKey = key.take(2) + actualOwner + "#" + value + suffix
                    val old = get(actualKey)
                    put(actualKey, if (old != null && old != legacy) "!ambiguous" else legacy)
                }
            }
    }

    private data class Snapshot(val epoch: Long, val groups: List<Group>)

    private class PreparationWaiter(private val action: () -> Unit) {
        @Volatile var cancelled = false

        fun dispatch() {
            if (!cancelled) action()
        }
    }

    @Volatile private var snapshot = Snapshot(0, emptyList())
    private var configured = false
    @Volatile private var prepared = false
    private var reviewedHost = false
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val retries = ConfigurationRetries()
    private var pendingRetry: Runnable? = null
    private val waiting = mutableListOf<PreparationWaiter>()
    private var pendingObserver: Pair<Context, ContentObserver>? = null

    @Synchronized
    fun detachObserver() {
        pendingObserver?.let { (context, observer) ->
            pendingObserver = null
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    fun isPrepared(): Boolean = prepared

    /** 検証が必要な場合はメインスレッドを止めずに解析結果を待つ。 */
    fun whenPrepared(context: Context, requireProof: Boolean = false, action: () -> Unit): CancelHandle {
        configure(context)
        if (context.packageName in DexKitConfig.HOSTS) {
            synchronized(this) {
                if (!prepared && (requireProof || !reviewedHost)) {
                    val waiter = PreparationWaiter(action)
                    waiting += waiter
                    // ホストの初期化前でもプロバイダへのアクセスを要求する。
                    if (pendingObserver == null) requestAndRetry(context)
                    return CancelHandle {
                        synchronized(this) {
                            // メインスレッドへの投稿後も未実行なら取り消せるようにする。
                            waiter.cancelled = true
                            waiting.remove(waiter)
                        }
                    }
                }
            }
        }
        action()
        return CancelHandle.NO_OP
    }

    @Synchronized
    fun cancelPendingPreparation() {
        main.removeCallbacksAndMessages(null)
        pendingRetry = null
        detachObserver()
        waiting.forEach { it.cancelled = true }
        waiting.clear()
    }

    /** 記録された契約をすべて満たす場合のみ、アプリのバージョン制限を解除する。 */
    fun provenTarget(loader: ClassLoader?): Boolean {
        if (!prepared) return false
        val data = group(loader)?.bindings?.filterKeys { it !in DexKitConfig.SHUTTER_MENU_BINDINGS } ?: return false
        return data.isNotEmpty() && data.values.all { it != null }
    }

    fun provesCameraResumeObserver(loader: ClassLoader): Boolean {
        if (!prepared) return false
        val bindings = group(loader)?.bindings ?: return false
        val proof = bindings[DexKitConfig.CAMERA_RESUME_PROOF] ?: return false
        return bindings[DexKitConfig.CAMERA_RESUME_CLASS] == proof
    }

    internal data class ShutterMenu(
        val owner: String,
        val getter: String,
        val flagType: String,
        val audioOwner: String?,
        val forceOwner: String?,
        val forceGetter: String?,
    )

    internal fun shutterMenu(loader: ClassLoader): ShutterMenu? {
        if (!prepared) return null
        val bindings = group(loader)?.bindings ?: return null
        return ShutterMenu(
            bindings[DexKitConfig.SHUTTER_MENU_OWNER] ?: return null,
            bindings[DexKitConfig.SHUTTER_MENU_GETTER] ?: return null,
            bindings[DexKitConfig.SHUTTER_MENU_FLAG_TYPE] ?: return null,
            bindings[DexKitConfig.SHUTTER_AUDIO_OWNER],
            bindings[DexKitConfig.FORCE_SHUTTER_OWNER],
            bindings[DexKitConfig.FORCE_SHUTTER_GETTER],
        )
    }

    private val owners = WeakHashMap<ClassLoader, Pair<Long, Group?>>()

    @Synchronized
    fun configure(context: Context) {
        if (
            configured ||
                (context.packageName != DexKitConfig.MODULE_ID &&
                    context.packageName !in DexKitConfig.HOSTS)
        )
            return
        configured = true
        DexRuntimeCache.configure(context)
        // 検証済みバージョンは解析と並行して起動し、未知のバージョンは結果を待つ。
        val initial = mutableListOf<Group>()
        for ((pkg, versions) in DexKitConfig.KNOWN_VERSIONS) {
            try {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                val version = context.packageManager.getPackageInfo(pkg, 0).longVersionCode
                if (pkg == context.packageName && version in versions) reviewedHost = true
                val bindings =
                    if (version in versions) emptyMap()
                    else DexKitConfig.CLASSES_BY_TARGET[pkg].orEmpty().associate { "C:$it" to null }
                initial += Group(listOf(info.sourceDir) + info.splitSourceDirs.orEmpty(), bindings)
            } catch (_: Exception) {
                /* 任意の対象パッケージが未インストール。 */
            }
        }
        snapshot = Snapshot(snapshot.epoch + 1, initial)
        connect(context)
    }

    /** 設定取得の成功時と可視性要求後に、初期スナップショットを作り直さず接続だけを再試行する。 */
    @Synchronized
    fun onProviderVisible(context: Context) {
        if (!configured || prepared || pendingObserver != null) return
        pendingRetry?.let { main.removeCallbacks(it) }
        pendingRetry = null
        connect(context)
        if (!prepared && pendingObserver == null) requestAndRetry(context)
    }

    private fun requestAndRetry(context: Context) {
        if (pendingRetry != null) return
        val delay = retries.nextDelay() ?: return
        requestConfigurationAccess(context)
        val retry = Runnable { onProviderVisible(context) }
        pendingRetry = retry
        main.postDelayed(retry, delay)
    }

    private fun connect(context: Context) {
        val uri = Uri.parse("content://${DexKitConfig.MODULE_ID}.dexkit/ready")
        fun read(): Boolean =
            try {
                val result =
                    DexRuntimeCache.callUnstable(context, uri, "bindings", context.packageName, null)
                if (result?.getInt("moduleVersion") != BuildConfig.VERSION_CODE ||
                    !result.getBoolean("ready")
                ) false
                else {
                    val bytes = result.getByteArray("snapshot") ?: return false
                    val raw = GenerationStore.decode(bytes).bindings
                    val packages = raw.keys.map { it.substringBefore('|') }.distinct()
                    val groups = packages.map { pkg ->
                        val values =
                            raw.filterKeys { it.startsWith("$pkg|") }
                                .mapKeys { it.key.substringAfter('|') }
                        val paths =
                            (0 until (values["paths.count"]?.toInt() ?: 0)).map {
                                checkNotNull(values["paths.$it"])
                            }
                        Group(
                            paths,
                            values.filterKeys {
                                it == DexKitConfig.CAMERA_RESUME_PROOF || it in DexKitConfig.SHUTTER_MENU_BINDINGS ||
                                    it.startsWith("C:") || it.startsWith("M:") || it.startsWith("F:")
                            },
                        )
                    }
                    snapshot = Snapshot(snapshot.epoch + 1, groups)
                    prepared = true
                    pendingRetry?.let { main.removeCallbacks(it) }
                    pendingRetry = null
                    waiting.forEach { main.post(it::dispatch) }
                    waiting.clear()
                    true
                }
            } catch (_: Exception) {
                false
            }
        if (read()) return
        val observer =
            object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    synchronized(this@DexSymbols) {
                        if (pendingObserver?.second === this && read()) detachObserver()
                    }
                }
            }
        pendingObserver = context to observer
        try {
            context.contentResolver.registerContentObserver(uri, false, observer)
        } catch (_: RuntimeException) {
            // 初回起動時はプロバイダがまだ見えず、監視登録も拒否されることがある。
            pendingObserver = null
            return
        }
        // 初回の読み取りと監視登録の間に完了した場合も取りこぼさない。
        if (read()) detachObserver()
    }

    private fun group(loader: ClassLoader?): Group? {
        if (loader == null) return null
        val current = snapshot
        synchronized(owners) {
            owners[loader]
                ?.takeIf { it.first == current.epoch }
                ?.let {
                    check(it.second?.ambiguous != true) { "Ambiguous APK classloader" }
                    return it.second
                }
        }
        val text = loader.toString()
        val matches = current.groups.filter { it.paths.any { path -> text.contains(path) } }
        // 別プラグインの同名クラスや特定できないローダーは使用しない。
        val found =
            if (matches.size > 1) Group(emptyList(), emptyMap(), true) else matches.singleOrNull()
        synchronized(owners) { owners[loader] = current.epoch to found }
        check(found?.ambiguous != true) { "Ambiguous APK classloader" }
        return found
    }

    fun findClass(name: String?, initialize: Boolean, loader: ClassLoader?): Class<*> {
        if (name == null) throw NullPointerException("name")
        if (name.startsWith("[")) {
            var dimensions = 0
            while (name.getOrNull(dimensions) == '[') dimensions++
            if (name.getOrNull(dimensions) == 'L' && name.endsWith(';')) {
                val component =
                    findClass(name.substring(dimensions + 1, name.length - 1), false, loader)
                return java.lang.reflect.Array.newInstance(component, *IntArray(dimensions))
                    .javaClass
            }
        }
        val existing =
            try {
                Class.forName(name, false, loader)
            } catch (_: ClassNotFoundException) {
                null
            }
        val requested = group(loader)
        val source =
            if (requested?.bindings?.containsKey("C:$name") == true) requested
            else existing?.let { group(it.classLoader) } ?: requested
        if (source != null) {
            val key = "C:$name"
            if (source.bindings.containsKey(key)) {
                val actual =
                    source.bindings[key]
                        ?: throw ClassNotFoundException("Unproven updated class: $name")
                val resolved = Class.forName(actual, false, loader)
                // 改名後のクラスは親ローダーにある別 APK のクラスと衝突し得る。
                // 名前が変わらない共有依存クラスでは通常の親ローダーへの委譲を維持する。
                if (actual != name && group(resolved.classLoader) !== source) {
                    throw ClassNotFoundException("Updated class belongs to another APK: $name")
                }
                return if (initialize) Class.forName(actual, true, loader) else resolved
            }
        }
        if (existing != null) return if (initialize) Class.forName(name, true, loader) else existing
        val candidates =
            snapshot.groups
                .mapNotNull { candidate ->
                    val actual = candidate.bindings["C:$name"] ?: return@mapNotNull null
                    val type =
                        try {
                            Class.forName(actual, false, loader)
                        } catch (_: ClassNotFoundException) {
                            return@mapNotNull null
                        }
                    if (group(type.classLoader) !== candidate) null else type
                }
                .distinct()
        val type =
            candidates.singleOrNull()
                ?: throw ClassNotFoundException("Missing or ambiguous updated class: $name")
        return if (initialize) Class.forName(type.name, true, loader) else type
    }

    fun findClass(name: String?): Class<*> =
        findClass(name, true, DexSymbols::class.java.classLoader)

    fun findClass(name: String?, loader: ClassLoader?): Class<*> = findClass(name, false, loader)

    fun logicalName(type: Class<*>): String {
        if (!type.isArray) return group(type.classLoader)?.classes?.get(type.name) ?: type.name
        var component = type
        var dimensions = 0
        while (component.isArray) {
            dimensions++
            component = component.componentType!!
        }
        return if (component.isPrimitive) type.name
        else "[".repeat(dimensions) + "L" + logicalName(component) + ";"
    }

    private fun symbolType(type: Class<*>): String =
        if (type.isArray) symbolType(type.componentType!!) + "[]" else logicalName(type)

    private fun methodKey(owner: Class<*>, name: String, params: Array<out Class<*>?>): String =
        "M:${logicalName(owner)}#$name(${params.joinToString(",") { symbolType(it ?: throw NullPointerException("parameter type")) }})"

    private fun methodName(owner: Class<*>, name: String, params: Array<out Class<*>?>): String {
        val data = group(owner.classLoader)?.bindings ?: return name
        val key = methodKey(owner, name, params)
        return if (data.containsKey(key))
            data[key] ?: throw NoSuchMethodException("Unproven updated method: $key")
        else name
    }

    fun declaredMethod(owner: Class<*>, name: String?, vararg params: Class<*>?): Method =
        if (name == null) throw NullPointerException("name")
        else if (params.any { it == null }) owner.getDeclaredMethod(name, *params)
        else owner.getDeclaredMethod(methodName(owner, name, params), *params)

    fun publicMethod(owner: Class<*>, name: String?, vararg params: Class<*>?): Method {
        if (name == null) throw NullPointerException("name")
        if (params.any { it == null }) return owner.getMethod(name, *params)
        val visited = mutableSetOf<Class<*>>()
        val pending = java.util.ArrayDeque<Class<*>>()
        pending.add(owner)
        while (pending.isNotEmpty()) {
            val type = pending.removeFirst()
            if (!visited.add(type)) continue
            val actual = methodName(type, name, params)
            if (actual != name) return owner.getMethod(actual, *params)
            type.superclass?.let(pending::add)
            type.interfaces.forEach(pending::add)
        }
        return owner.getMethod(name, *params)
    }

    private fun fieldName(owner: Class<*>, name: String): String {
        val data = group(owner.classLoader)?.bindings ?: return name
        val key = "F:${logicalName(owner)}#$name"
        return if (data.containsKey(key))
            data[key] ?: throw NoSuchFieldException("Unproven updated field: $key")
        else name
    }

    fun declaredField(owner: Class<*>, name: String?): Field =
        if (name == null) throw NullPointerException("name")
        else owner.getDeclaredField(fieldName(owner, name))

    fun publicField(owner: Class<*>, name: String?): Field {
        if (name == null) throw NullPointerException("name")
        val visited = mutableSetOf<Class<*>>()
        fun translated(type: Class<*>): String? {
            if (!visited.add(type)) return null
            val actual = fieldName(type, name)
            if (actual != name) return actual
            for (contract in type.interfaces) translated(contract)?.let {
                return it
            }
            return type.superclass?.let(::translated)
        }
        translated(owner)?.let {
            return owner.getField(it)
        }
        return owner.getField(name)
    }

    /** 検証済みの名前に変換した後のオーバーロードとボックス化の解決は呼び出し側に任せる。 */
    fun invocationName(owner: Class<*>, name: String, parameterCount: Int): String {
        var current: Class<*>? = owner
        while (current != null) {
            val group = group(current.classLoader)
            val names = group?.invocations?.get("M:${logicalName(current)}#$name#$parameterCount")
            if (names != null) {
                check(names.size == 1 && names.single() != null) {
                    "Unproven or ambiguous invocation"
                }
                return names.single()!!
            }
            current = current.superclass
        }
        return name
    }

    fun memberName(member: Member): String {
        val data = group(member.declaringClass.classLoader) ?: return member.name
        val prefix = if (member is Method) "M:" else "F:"
        val suffix =
            if (member is Method) "(${member.parameterTypes.joinToString(",") { symbolType(it) }})"
            else ""
        val legacy = data.members[prefix + member.declaringClass.name + "#" + member.name + suffix]
        check(legacy != "!ambiguous") { "Ambiguous updated member" }
        if (legacy != null) return legacy
        val key = prefix + logicalName(member.declaringClass) + "#" + member.name + suffix
        check(!data.bindings.containsKey(key) || data.bindings[key] != null) {
            "Unproven updated member"
        }
        return member.name
    }
}

fun Class<*>.compatibleDeclaredMethod(name: String?, vararg params: Class<*>?): Method =
    DexSymbols.declaredMethod(this, name, *params)

fun Class<*>.compatibleMethod(name: String?, vararg params: Class<*>?): Method =
    DexSymbols.publicMethod(this, name, *params)

fun Class<*>.compatibleDeclaredField(name: String?): Field = DexSymbols.declaredField(this, name)

fun Class<*>.compatibleField(name: String?): Field = DexSymbols.publicField(this, name)

fun ClassLoader.compatibleClass(name: String?): Class<*> = DexSymbols.findClass(name, false, this)

fun Class<*>.compatibleName(): String = DexSymbols.logicalName(this)

fun File.compatibleName(): String = name

fun java.lang.Thread.compatibleName(): String = name

fun java.lang.Package.compatibleName(): String = name

fun Member.compatibleName(): String = DexSymbols.memberName(this)
