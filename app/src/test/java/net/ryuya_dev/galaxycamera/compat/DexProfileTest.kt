package net.ryuya_dev.galaxycamera.compat

import java.security.MessageDigest
import net.ryuya_dev.galaxycamera.compat.DexKitEngine.MemberShape
import net.ryuya_dev.galaxycamera.compat.DexKitEngine.strings
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DexProfileTest {
    private fun JSONObject.objects(key: String): List<JSONObject> =
        getJSONArray(key).let { items -> List(items.length()) { items.getJSONObject(it) } }

    @Test
    fun resourcesMatchHostSdkHashAndEveryRequiredKey() {
        val loader = requireNotNull(javaClass.classLoader)
        val digest = MessageDigest.getInstance("SHA-256")
        val features = mutableSetOf<HookFeature>()
        assertNull(loader.getResource("oneui-dexkit-profiles.json"))
        assertNull(loader.getResource("oneui-dexkit/36/com.android.systemui.json"))
        assertEquals(DexKitConfig.TARGETS, DexKitConfig.PROFILE_PACKAGES[37])
        for (pkg in DexKitConfig.TARGETS.sorted()) {
            val path = DexKitConfig.resourcePath(37, pkg)
            digest.update(requireNotNull(loader.getResourceAsStream(path)).use { it.readBytes() })
            val profile = DexKitConfig.loadProfile(37, pkg)
            assertTrue(profile.getLong("versionCode") in DexKitConfig.KNOWN_VERSIONS.getValue(pkg))
            val classes = profile.objects("classes")
            assertEquals(DexKitConfig.CLASSES_BY_TARGET.getValue(pkg).toSet(), classes.map { it.getString("name") }.toSet())
            val keys = mutableSetOf<String>()
            val signatures = mutableSetOf<Pair<String, String>>()
            val ambiguous = mutableSetOf<String>()
            val references = mutableSetOf<String>()
            for (seed in classes) {
                val owner = seed.getString("name")
                assertTrue(keys.add("C:$owner"))
                for (method in seed.objects("methods")) {
                    val name = method.getString("name")
                    val key = "M:$owner#$name(${method.strings("params").joinToString(",")})"
                    assertEquals(key, method.getString("key"))
                    // 戻り値だけが異なるブリッジメソッドは、必須契約とフィールド照合から除外する。
                    assertTrue(key, signatures.add(key to method.getString("returns")))
                    if (!keys.add(key)) ambiguous.add(key)
                    if (DexKitEngine.stableName(name) || method.strings("anchors").isNotEmpty()) {
                        assertFalse(method.has("ops") || method.has("invokes"))
                    }
                    assertEquals(method.has("ops"), method.has("invokes"))
                }
                for (field in seed.objects("fields")) {
                    val name = field.getString("name")
                    val key = "F:$owner#$name"
                    assertEquals(key, field.getString("key"))
                    assertTrue(key, keys.add(key))
                    references.addAll(field.strings("readers"))
                    references.addAll(field.strings("writers"))
                    if (DexKitEngine.stableName(name)) assertFalse(field.has("readers") || field.has("writers"))
                }
            }
            keys.removeAll(ambiguous)
            assertTrue(keys.containsAll(references))
            val contracts = profile.getJSONObject("contracts")
            for (name in contracts.keys()) {
                assertTrue(features.add(HookFeature.valueOf(name)))
                val required = contracts.strings(name)
                assertTrue(required.any { it.startsWith("C:") })
                assertTrue(required.any { it.startsWith("M:") || it.startsWith("F:") })
                for (key in required) assertTrue("$pkg / $name / $key", key in keys)
            }
        }
        assertEquals(HookFeature.entries.toSet(), features)
        assertEquals(DexKitConfig.PROFILE_HASH, digest.digest().joinToString("") { "%02x".format(it) })
    }

    @Test
    fun nonExactAssistantResolvesSingleMethodAndroidxTypesAndSkipsUnrelatedChanges() {
        val profile = DexKitConfig.loadProfile(37, "com.samsung.android.app.cameraassistant")
        val required = profile.getJSONObject("contracts").strings("ASSISTANT")
        val bindings = mutableMapOf<String, String?>()
        for (seed in profile.objects("classes")) {
            val owner = seed.getString("name")
            val methods = seed.objects("methods")
            val fields = seed.objects("fields")
            // 無関係なクラスの消失を再現し、全件一致の経路を使えなくする。
            if ("C:$owner" !in required) {
                bindings["C:$owner"] = null
                continue
            }
            val members = methods.map {
                MemberShape(it.getString("name"), it.getString("returns"), it.strings("params"), it.getBoolean("static"))
            } + fields.map {
                MemberShape(it.getString("name"), it.getString("type"), null, it.getBoolean("static"))
            }
            val parent = seed.getString("super")
            assertTrue(owner, DexKitEngine.matchesNamedShape(seed, parent, members))
            assertTrue(owner, DexKitEngine.acceptsNamedShape(seed))
            assertFalse(DexKitEngine.matchesNamedShape(seed, parent, members + members.first()))
            assertFalse(DexKitEngine.matchesNamedShape(seed, parent, members.drop(1)))
            assertFalse(DexKitEngine.matchesNamedShape(seed, "wrong.Parent", members))
            bindings["C:$owner"] = owner
            for (entry in methods + fields) bindings[entry.getString("key")] = entry.getString("name")
        }
        assertTrue(bindings.values.contains(null))
        assertEquals(setOf(HookFeature.ASSISTANT), DexKitEngine.provenFeatures(profile, bindings))
        bindings["C:androidx.preference.PreferenceCategory"] = null
        assertTrue(DexKitEngine.provenFeatures(profile, bindings).isEmpty())
    }

    @Test
    fun cameraRejectsOnlyContractsThatUseAMissingSymbol() {
        val profile = DexKitConfig.loadProfile(37, "com.sec.android.app.camera")
        val contracts = profile.getJSONObject("contracts")
        val features = contracts.keys().asSequence().map(HookFeature::valueOf).toSet()
        val values = features.flatMap { contracts.strings(it.name) }.associateWith<String, String?> { "resolved" }.toMutableMap()
        values["M:unrelated#method()"] = null
        assertEquals(features, DexKitEngine.provenFeatures(profile, values))
        values["M:vc.j#V(int,l9.f0)"] = null
        val remaining = DexKitEngine.provenFeatures(profile, values)
        assertFalse(HookFeature.VIDEO in remaining)
        assertFalse(HookFeature.ZOOM in remaining)
        assertTrue(HookFeature.WIDE_LIGHT in remaining)
        assertTrue(HookFeature.PANEL_LIGHT in remaining)
        values.remove("C:com.samsung.android.camera.core2.maker.MakerBase")
        assertFalse(HookFeature.PANEL_LIGHT in DexKitEngine.provenFeatures(profile, values))
    }

    @Test
    fun allRequiredClassesHaveEvidenceWithoutAnApkHashMatch() {
        for (pkg in DexKitConfig.TARGETS) {
            val profile = DexKitConfig.loadProfile(37, pkg)
            val contracts = profile.getJSONObject("contracts")
            val required = contracts.keys().asSequence().flatMap { contracts.strings(it) }.toSet()
            val classes = profile.objects("classes")
            val typedArguments = classes.flatMap { it.objects("methods") }
                .filter { it.getString("key") in required }
                .flatMap { it.strings("params") }.toSet()
            for (seed in classes) {
                val name = seed.getString("name")
                if ("C:$name" !in required) continue
                val confirmedArgument = name in typedArguments &&
                    seed.objects("methods").isEmpty() && seed.objects("fields").isEmpty()
                assertTrue("$pkg / $name", DexKitEngine.acceptsNamedShape(seed) ||
                    seed.strings("anchors").size >= 2 || confirmedArgument)
            }
        }
    }
}
