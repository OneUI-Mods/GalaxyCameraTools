package net.ryuya_dev.galaxycamera.compat

import java.io.File
import java.lang.reflect.Modifier
import java.security.MessageDigest
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.MethodData

/** 文字列と型の契約を照合し、候補が一意に決まらない場合は採用しない。 */
object DexKitEngine {
    private const val ENUM_FIELD = 0x4000

    fun explore(apk: File, profile: JSONObject): Map<String, String?> {
        val exactApk =
            profile.getString("sha256") ==
                File(apk.path).inputStream().use { stream ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val bytes = ByteArray(65536)
                    while (true) {
                        val count = stream.read(bytes)
                        if (count < 0) break
                        digest.update(bytes, 0, count)
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }
        return inspectApk(apk) { bridge ->
            val output = linkedMapOf<String, String?>()
            val seeds = profile.getJSONArray("classes")
            val namedClasses = if (exactApk) emptyMap() else {
                (0 until seeds.length()).associate { index ->
                    val name = seeds.getJSONObject(index).getString("name")
                    name to bridge.getClassData(name)
                }
            }
            // 別のクラスの変更で、形が一致するクラスの短いメンバー名まで無効にしない。
            val namedMatches = (0 until seeds.length()).mapNotNull { index ->
                val seed = seeds.getJSONObject(index)
                val name = seed.getString("name")
                if (exactApk || matchesNamedClass(seed, namedClasses[name])) name else null
            }.toSet()
            val exact = exactApk || namedMatches.size == seeds.length()
            val verifiedOwners = mutableSetOf<String>()
            val ambiguous = mutableSetOf<String>()
            val classes = linkedMapOf<String, ClassData?>()
            for (i in 0 until seeds.length()) {
                val seed = seeds.getJSONObject(i)
                val original = seed.getString("name")
                val anchors = seed.strings("anchors")
                val named = original in namedMatches
                val found = when {
                    exact -> namedClasses[original] ?: bridge.getClassData(original)
                    named && stableClassName(original) && acceptsNamedShape(seed) -> namedClasses[original]
                    anchors.size >= 2 -> bridge.findClass { matcher { usingStrings(anchors) } }.singleOrNull()
                    named && acceptsNamedShape(seed) -> namedClasses[original]
                    else -> null
                }
                if (named && found?.name == original) verifiedOwners += original
                classes[original] = found
                output["C:$original"] = found?.name
            }
            if (!exact) {
                // 安定したクラス名に加えて、親クラスと名前付きメソッドの型も確認する。
                repeat(3) {
                    fun mappedType(type: String): String =
                        if (type.endsWith("[]")) mappedType(type.removeSuffix("[]")) + "[]"
                        else classes[type]?.name ?: type
                    for (i in 0 until seeds.length()) {
                        val seed = seeds.getJSONObject(i)
                        val name = seed.getString("name")
                        if (
                            classes[name] != null ||
                                !stableClassName(name)
                        )
                            continue
                        val candidate = namedClasses[name] ?: continue
                        val parent = candidate.superClass?.name
                        if (parent != null && seed.has("super") && parent != mappedType(seed.optString("super"))) continue
                        val methods = seed.getJSONArray("methods")
                        val contracts =
                            (0 until methods.length()).count { index ->
                                val old = methods.getJSONObject(index)
                                val methodName = old.getString("name")
                                stableName(methodName) &&
                                    candidate.methods.count { actual ->
                                        actual.name == methodName &&
                                            actual.paramTypeNames ==
                                                old.strings("params").map(::mappedType) &&
                                            actual.returnTypeName ==
                                                mappedType(old.getString("returns")) &&
                                            Modifier.isStatic(actual.modifiers) ==
                                                old.getBoolean("static")
                                    } == 1
                            }
                        if (contracts >= 1) {
                            classes[name] = candidate
                            output["C:$name"] = candidate.name
                        }
                    }
                }
                // 文字列のない内部状態クラスは、確定した所有者と親クラスの関係から一意に絞る。
                repeat(3) {
                    for (i in 0 until seeds.length()) {
                        val seed = seeds.getJSONObject(i)
                        val name = seed.getString("name")
                        if (classes[name] != null) continue
                        val parentType = seed.optString("super")
                        if (!(parentType.startsWith("android.") || parentType.startsWith("java.")))
                            continue
                        val candidates = linkedMapOf<String, ClassData>()
                        for (j in 0 until seeds.length()) {
                            val ownerSeed = seeds.getJSONObject(j)
                            val owner = classes[ownerSeed.getString("name")] ?: continue
                            val fields = ownerSeed.getJSONArray("fields")
                            if (
                                (0 until fields.length()).none {
                                    fields.getJSONObject(it).getString("type") == name
                                }
                            )
                                continue
                            for (field in owner.fields) {
                                val type = bridge.getClassData(field.typeName) ?: continue
                                if (type.superClass?.name != parentType) continue
                                val required = seed.getJSONArray("fields")
                                val sdkTypes =
                                    (0 until required.length())
                                        .map { required.getJSONObject(it).getString("type") }
                                        .filter {
                                            it.startsWith("android.") || it.startsWith("java.")
                                        }
                                        .groupingBy { it }
                                        .eachCount()
                                val available =
                                    type.fields.map { it.typeName }.groupingBy { it }.eachCount()
                                if (
                                    sdkTypes.isNotEmpty() &&
                                        sdkTypes.all { (key, count) ->
                                            (available[key] ?: 0) >= count
                                        }
                                )
                                    candidates[type.name] = type
                            }
                        }
                        val found = candidates.values.singleOrNull() ?: continue
                        classes[name] = found
                        output["C:$name"] = found.name
                    }
                }
                val collisions =
                    classes.entries
                        .filter { it.value != null }
                        .groupBy { it.value!!.name }
                        .values
                        .filter { it.size > 1 }
                for (group in collisions) for (entry in group) {
                    ambiguous += entry.key
                    classes[entry.key] = null
                    output["C:${entry.key}"] = null
                }
            }
            fun mapped(type: String): String =
                if (type.endsWith("[]")) mapped(type.removeSuffix("[]")) + "[]"
                else classes[type]?.name ?: type
            val emptyTypes = (0 until seeds.length()).mapNotNull { index ->
                val seed = seeds.getJSONObject(index)
                seed.getString("name").takeIf {
                    seed.getJSONArray("methods").length() == 0 && seed.getJSONArray("fields").length() == 0
                }
            }.toSet()
            val allMatched = linkedMapOf<String, MethodData>()
            for (i in 0 until seeds.length()) {
                val seed = seeds.getJSONObject(i)
                val original = seed.getString("name")
                val found = classes[original]
                val methods = seed.getJSONArray("methods")
                val matched = allMatched
                for (j in 0 until methods.length()) {
                    val method = methods.getJSONObject(j)
                    val key = method.getString("key")
                    val params = method.strings("params").map(::mapped)
                    val returns = mapped(method.getString("returns"))
                    val oldName = method.getString("name")
                    val anchors = method.strings("anchors")
                    val invokes = method.strings("invokes")
                    val ops = method.optString("ops")
                    val candidates =
                        found
                            ?.methods
                            ?.filter { candidate ->
                                candidate.paramTypeNames == params &&
                                    candidate.returnTypeName == returns &&
                                    Modifier.isStatic(candidate.modifiers) ==
                                        method.getBoolean("static") &&
                                    when {
                                        original in verifiedOwners -> candidate.name == oldName
                                        anchors.isNotEmpty() ->
                                            candidate.usingStrings.containsAll(anchors)
                                        stableName(oldName) -> candidate.name == oldName
                                        ops.isNotEmpty() && invokes.isNotEmpty() ->
                                            opcodeHash(candidate) == ops &&
                                                candidate.invokes
                                                    .map { it.descriptor }
                                                    .containsAll(invokes)
                                        else -> false
                                    }
                            }
                            .orEmpty()
                    val candidate = candidates.singleOrNull()
                    // 戻り値だけが異なるブリッジメソッドは短縮キーで一意に表せない。
                    if (output.containsKey(key)) {
                        if (output[key] != candidate?.name) output[key] = null
                        matched.remove(key)
                        continue
                    }
                    output[key] = candidate?.name
                    if (candidate != null) {
                        matched[key] = candidate
                        // 定義にメンバーがない引数型は、照合済みのメソッド署名からだけ補完する。
                        for (type in method.strings("params") + method.getString("returns")) {
                            if (type in emptyTypes && type in namedMatches && type !in ambiguous &&
                                classes[type] == null && classes.values.none { it?.name == type }
                            ) {
                                classes[type] = namedClasses[type]
                                output["C:$type"] = namedClasses[type]?.name
                            }
                        }
                    }
                }
            }
            for (i in 0 until seeds.length()) {
                val seed = seeds.getJSONObject(i)
                val original = seed.getString("name")
                val found = classes[original]
                val fields = seed.getJSONArray("fields")
                for (j in 0 until fields.length()) {
                    val field = fields.getJSONObject(j)
                    val key = field.getString("key")
                    val oldName = field.getString("name")
                    val type = mapped(field.getString("type"))
                    val readers =
                        field.strings("readers").mapNotNull { allMatched[it]?.descriptor }.toSet()
                    val writers =
                        field.strings("writers").mapNotNull { allMatched[it]?.descriptor }.toSet()
                    val candidates =
                        found
                            ?.fields
                            ?.filter { candidate ->
                                candidate.typeName == type &&
                                    Modifier.isStatic(candidate.modifiers) ==
                                        field.getBoolean("static") &&
                                    if (original in verifiedOwners || stableName(oldName)) candidate.name == oldName
                                    else
                                        (readers.isNotEmpty() || writers.isNotEmpty()) &&
                                            candidate.readers
                                                .map { it.descriptor }
                                                .containsAll(readers) &&
                                            candidate.writers
                                                .map { it.descriptor }
                                                .containsAll(writers)
                            }
                            .orEmpty()
                    output[key] = candidates.singleOrNull()?.name
                }
            }
            for (feature in provenFeatures(profile, output)) output[feature.proofKey] = "1"
            if (profile.getString("package") == "com.sec.android.app.camera") {
                output.putAll(shutterSoundMenu(bridge))
                cameraResumeObserver(bridge)?.let { observer ->
                    output[DexKitConfig.CAMERA_RESUME_CLASS] = observer
                    output[DexKitConfig.CAMERA_RESUME_PROOF] = observer
                }
            }
            output
        }
    }

    /** Android 15・16 ではライフサイクルから呼ばれる二つの登録処理を確認する。 */
    fun exploreCameraStartup(apk: File): Map<String, String?> =
        inspectApk(apk) { bridge ->
            val shutdownAnchors = listOf("registerShutdownReceiver", "android.intent.action.SCREEN_OFF")
            val observers = bridge.findMethod { matcher { usingStrings(shutdownAnchors) } }
                .mapNotNull { shutdown ->
                    val owner = shutdown.declaredClass ?: return@mapNotNull null
                    if (!instanceVoid(shutdown, emptyList()) ||
                        !shutdown.usingStrings.containsAll(shutdownAnchors) ||
                        !hasCameraOwner(owner)
                    ) return@mapNotNull null
                    val foreground = owner.methods.singleOrNull {
                        instanceVoid(it, emptyList()) &&
                            it.usingStrings.containsAll(listOf(
                                "registerForegroundLifetimeReceiver",
                                "android.intent.action.ACTION_SHUTDOWN",
                            ))
                    } ?: return@mapNotNull null
                    val resume = owner.methods.singleOrNull(::isLifecycleResume) ?: return@mapNotNull null
                    val calls = resume.invokes.map { it.descriptor }
                    owner.name.takeIf { shutdown.descriptor in calls && foreground.descriptor in calls }
                }
            shutterSoundMenu(bridge).toMutableMap().apply {
                observers.singleOrNull()?.let { observer ->
                    put(DexKitConfig.CAMERA_RESUME_CLASS, observer)
                    put(DexKitConfig.CAMERA_RESUME_PROOF, observer)
                }
            }
        }

    private fun shutterSoundMenu(bridge: DexKitBridge): Map<String, String?> {
        val flag = bridge.findField { matcher { name(DexKitConfig.SHUTTER_SOUND_FLAG) } }
            .singleOrNull {
                Modifier.isStatic(it.modifiers) && it.declaredClassName == it.typeName &&
                    it.accessFlags and ENUM_FIELD != 0
            } ?: return emptyMap()
        val settingReaders = bridge.findField { matcher { name("SHUTTER_SOUND") } }
            .filter { Modifier.isStatic(it.modifiers) && it.declaredClassName == it.typeName }
            .flatMap { it.readers }
            .mapTo(HashSet()) { it.descriptor }
        val readers = flag.readers.filter { it.descriptor in settingReaders }
        val soundGate = readers.singleOrNull {
            it.returnTypeName == "boolean" && it.paramTypeNames.isEmpty() && !Modifier.isStatic(it.modifiers) &&
                "isPlaySoundAvailable : Sound option is turned off." in it.usingStrings
        } ?: return emptyMap()
        val getter = soundGate.invokes.filter {
            Modifier.isStatic(it.modifiers) && it.returnTypeName == "boolean" && it.paramTypeNames == listOf(flag.typeName)
        }.distinctBy { it.descriptor }.singleOrNull() ?: return emptyMap()
        if (readers.none { reader ->
                reader.descriptor != soundGate.descriptor &&
                    reader.invokes.any { it.descriptor == getter.descriptor }
            }) return emptyMap()
        val settingsRead =
            "Landroid/provider/Settings\$System;->getInt(Landroid/content/ContentResolver;Ljava/lang/String;I)I"
        fun readsForceSetting(method: MethodData) =
            DexKitConfig.FORCED_SHUTTER_SETTING in method.usingStrings &&
                method.invokes.any { it.descriptor == settingsRead } &&
                method.invokes.any { it.descriptor == getter.descriptor }

        val forceCheck = bridge.findMethod { matcher { usingStrings(DexKitConfig.FORCED_SHUTTER_SETTING) } }
            .singleOrNull {
                Modifier.isStatic(it.modifiers) && it.returnTypeName == "boolean" &&
                    it.paramTypeNames == listOf("android.content.Context") && readsForceSetting(it)
            }
        val resume = if (forceCheck == null) {
            soundGate.declaredClass?.methods?.singleOrNull { isLifecycleResume(it) && readsForceSetting(it) }
        } else null
        return buildMap {
            put(DexKitConfig.SHUTTER_MENU_OWNER, getter.declaredClassName)
            put(DexKitConfig.SHUTTER_MENU_GETTER, getter.name)
            put(DexKitConfig.SHUTTER_MENU_FLAG_TYPE, flag.typeName)
            resume?.declaredClassName?.let { put(DexKitConfig.SHUTTER_AUDIO_OWNER, it) }
            forceCheck?.let {
                put(DexKitConfig.FORCE_SHUTTER_OWNER, it.declaredClassName)
                put(DexKitConfig.FORCE_SHUTTER_GETTER, it.name)
            }
        }
    }

    private inline fun <T> inspectApk(apk: File, scan: (DexKitBridge) -> T): T {
        System.loadLibrary("dexkit")
        return DexKitBridge.create(apk.path).use { bridge ->
            bridge.setThreadNum(2)
            scan(bridge)
        }
    }

    private fun instanceVoid(method: MethodData, parameters: List<String>): Boolean =
        method.paramTypeNames == parameters && method.returnTypeName == "void" &&
            !Modifier.isStatic(method.modifiers)

    private fun isLifecycleResume(method: MethodData): Boolean =
        method.name == "onResume" && instanceVoid(method, listOf("androidx.lifecycle.LifecycleOwner"))

    private fun hasCameraOwner(owner: ClassData?): Boolean =
        owner?.fields?.count {
            it.typeName == "com.sec.android.app.camera.Camera" && !Modifier.isStatic(it.modifiers)
        } == 1

    private fun cameraResumeObserver(bridge: DexKitBridge): String? {
        val anchors = listOf("registerShutdownReceiver", "registerForegroundLifetimeReceiver", "registerReceivers done")
        return bridge.findMethod { matcher { usingStrings(anchors) } }.filter { method ->
            isLifecycleResume(method) && method.usingStrings.containsAll(anchors) &&
                hasCameraOwner(method.declaredClass)
        }.singleOrNull()?.declaredClassName
    }

    /** フィールドは引数なしのメソッドと区別するため、引数列を null にする。 */
    internal data class MemberShape(
        val name: String,
        val type: String,
        val parameters: List<String>?,
        val isStatic: Boolean,
    )

    private fun matchesNamedClass(seed: JSONObject, candidate: ClassData?): Boolean {
        if (candidate == null) return false
        val members = buildList {
            for (method in candidate.methods) {
                add(MemberShape(method.name, method.returnTypeName, method.paramTypeNames, Modifier.isStatic(method.modifiers)))
            }
            for (field in candidate.fields) {
                add(MemberShape(field.name, field.typeName, null, Modifier.isStatic(field.modifiers)))
            }
        }
        return matchesNamedShape(seed, candidate.superClass?.name, members)
    }

    internal fun matchesNamedShape(seed: JSONObject, parent: String?, members: List<MemberShape>): Boolean {
        if (parent != null && seed.has("super") && parent != seed.optString("super")) return false
        val counts = members.groupingBy { it }.eachCount()
        for (kind in listOf("methods", "fields")) {
            val entries = seed.getJSONArray(kind)
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                val expected = MemberShape(
                    entry.getString("name"),
                    entry.getString(if (kind == "methods") "returns" else "type"),
                    if (kind == "methods") entry.strings("params") else null,
                    entry.getBoolean("static"),
                )
                if (counts[expected] != 1) return false
            }
        }
        return true
    }

    /** 名前だけで短い難読化クラスを採用しない。全シグネチャの一致を確認した後に使う。 */
    internal fun acceptsNamedShape(seed: JSONObject): Boolean {
        val methods = seed.getJSONArray("methods").length()
        val fields = seed.getJSONArray("fields").length()
        if (methods + fields == 0) return false
        if (stableClassName(seed.getString("name"))) return true
        if (methods + fields < 3) return false
        val shapes = mutableSetOf<String>()
        for (index in 0 until methods) {
            val method = seed.getJSONArray("methods").getJSONObject(index)
            shapes += method.strings("params").joinToString(",") + "->" + method.getString("returns")
        }
        for (index in 0 until fields) shapes += seed.getJSONArray("fields").getJSONObject(index).getString("type")
        return shapes.size >= 2
    }

    private fun stableClassName(name: String): Boolean =
        (name.startsWith("com.") || name.startsWith("androidx.")) &&
            name.substringAfterLast('.').split('$').all(::stableName)

    internal fun provenFeatures(profile: JSONObject, bindings: Map<String, String?>): Set<HookFeature> {
        val contracts = profile.getJSONObject("contracts")
        return HookFeature.entries.filterTo(mutableSetOf()) { feature ->
            val required = contracts.strings(feature.name)
            required.isNotEmpty() && required.all { !bindings[it].isNullOrBlank() }
        }
    }

    private val numberedName = Regex("[a-zA-Z]\\d+")

    internal fun stableName(name: String): Boolean =
        name.length >= 4 && name.any { it.isLowerCase() } && !name.matches(numberedName)

    fun opcodeHash(method: MethodData): String =
        if (method.opCodes.size < 8) ""
        else GenerationStore.digest(method.opCodes.joinToString(","))

    fun JSONObject.strings(key: String): List<String> =
        optJSONArray(key)?.let { array -> (0 until array.length()).map { array.getString(it) } }.orEmpty()
}
