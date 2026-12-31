package net.ryuya_dev.galaxycamera

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.compat.compatibleName
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.HashMap
import java.util.WeakHashMap
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

/** Camera Assistant の標準設定画面と共有設定を連携する。 */
class AssistantUi17(runtime: HostRuntime) {
    internal data class SwitchSpec(val key: String, val titleRes: Int, val summaryRes: Int)

    internal data class GroupSpec(
        val key: String,
        val order: Int,
        val titleRes: Int,
        val switches: List<SwitchSpec>,
        val showApplyHint: Boolean = false,
    )

    private val rt: HostRuntime
    private val states: MutableMap<Any?, AssistantUi17.State?> =
        WeakHashMap<Any?, AssistantUi17.State?>()
    private var resumed: WeakReference<Any?> = WeakReference<Any?>(null)
    private var preference: Class<*>? = null
    private var category: Class<*>? = null
    private var changeListener: Class<*>? = null

    init {
        rt = runtime
    }

    @Throws(Exception::class)
    fun install() {
        val l = rt.loader
        preference = DexSymbols.findClass("androidx.preference.Preference", false, l)
        category = DexSymbols.findClass("androidx.preference.PreferenceCategory", false, l)
        changeListener =
            DexSymbols.findClass(
                "androidx.preference.Preference\$OnPreferenceChangeListener",
                false,
                l,
            )
        val fragment = DexSymbols.findClass("com.samsung.android.app.cameraassistant.a1", false, l)
        for (method in arrayOf<String>("onResume", "i")) ModernHook.findAndHookMethod(
            fragment,
            method,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.hasThrowable()) return
                    try {
                        bind(p.thisObject)
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            fragment,
            "onDestroy",
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (resumed.get() === p.thisObject) resumed.clear()
                    states.remove(p.thisObject)
                }
            },
        )
        rt.onChanged(
            Runnable {
                val current = resumed.get()
                if (current != null)
                    try {
                        bind(current)
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
            }
        )
        rt.onReloadReady { states.isEmpty() }
        rt.ready()
    }

    @Throws(Exception::class)
    private fun bind(fragment: Any?) {
        resumed = WeakReference<Any?>(fragment)
        if (!rt.available()) return
        val screen = Reflect.call(fragment!!, "getPreferenceScreen")
        if (screen == null) return
        val state = states.get(fragment)
        if (state != null && state.screen === screen) {
            state.refresh()
            return
        }
        if (Reflect.call(screen, "getPreferenceCount") as Int == 0) return
        val host = Reflect.call(fragment, "requireContext") as Context
        val strings = host.createPackageContext(BuildConfig.APPLICATION_ID, 0)
        rt.guard.arm()
        val created = State(screen)
        val nativeSwitch = DexSymbols.findClass(
            "com.samsung.android.app.cameraassistant.CameraSwitchPreference",
            false,
            rt.loader,
        ).getConstructor(Context::class.java, AttributeSet::class.java)
        val support = UltraTeleDeviceSupport.detect(host)
        for (section in visibleGroups(support.skipTele, support.macro)) {
            val group = category!!.getConstructor(Context::class.java).newInstance(host)
            // 純正の a1.l() は未知のキーを持つカテゴリの見出しを消すため、キーは null のままにする。
            call(group, "setTitle", CharSequence::class.java, strings.getText(section.titleRes))
            call(group, "setOrder", Int::class.javaPrimitiveType, section.order)
            call(screen, "addPreference", preference, group)
            for ((index, spec) in section.switches.withIndex()) {
                val pref = nativeSwitch.newInstance(host, null)
                val title = strings.getText(spec.titleRes)
                val displayTitle = if (spec.key == ConfigProvider.ANIMATION) {
                    "${strings.getText(R.string.tab_raw)}: $title"
                } else title
                call(pref, "setKey", String::class.java, "galaxycamera.${spec.key}")
                call(pref, "setOrder", Int::class.javaPrimitiveType, index)
                call(pref, "setPersistent", Boolean::class.javaPrimitiveType, false)
                call(pref, "setTitle", CharSequence::class.java, displayTitle)
                call(pref, "setSummary", CharSequence::class.java, strings.getText(spec.summaryRes))
                call(pref, "setOnPreferenceChangeListener", changeListener, settingListener(host, spec.key))
                call(group, "addPreference", preference, pref)
                created.preferences[spec.key] = pref
            }
            if (section.showApplyHint) {
                val hint = preference!!.getConstructor(Context::class.java).newInstance(host)
                call(hint, "setKey", String::class.java, "galaxycamera.apply_hint")
                call(hint, "setOrder", Int::class.javaPrimitiveType, section.switches.size)
                call(hint, "setSummary", CharSequence::class.java, strings.getText(R.string.assistant_apply_hint))
                call(hint, "setSelectable", Boolean::class.javaPrimitiveType, false)
                call(group, "addPreference", preference, hint)
            }
        }
        states[fragment] = created
        created.refresh()
        rt.report("ASSISTANT: native settings connected")
    }

    private fun settingListener(host: Context, key: String): Any =
        Proxy.newProxyInstance(
            rt.loader,
            arrayOf(changeListener),
            InvocationHandler { proxy, method, args ->
                if (method.declaringClass == Any::class.java) {
                    return@InvocationHandler when (method.compatibleName()) {
                        "equals" -> proxy === args?.firstOrNull()
                        "hashCode" -> System.identityHashCode(proxy)
                        else -> "Galaxy Camera Tools preference"
                    }
                }
                if (method.compatibleName() != "onPreferenceChange" || args?.size != 2) {
                    return@InvocationHandler false
                }
                val value = args[1] as? Boolean ?: return@InvocationHandler false
                try {
                    val next = Bundle().apply { putBoolean(key, value) }
                    host.contentResolver.call(ConfigProvider.URI!!, "set", null, next)
                    true
                } catch (error: RuntimeException) {
                    rt.report("ASSISTANT: unable to save setting")
                    false
                }
            },
        )

    private inner class State(root: Any) {
        @JvmField val screen: Any
        @JvmField val preferences: MutableMap<String?, Any?> = HashMap<String?, Any?>()

        init {
            screen = root
        }

        @Throws(Exception::class)
        fun refresh() {
            val options =
                rt.context.getContentResolver().call(ConfigProvider.URI!!, "get", null, null)
            if (options == null) return
            for (entry in preferences.entries) AssistantUi17.call(
                entry.value!!,
                "setChecked",
                Boolean::class.javaPrimitiveType,
                options.getBoolean(entry.key, false),
            )
        }
    }

    companion object {
        // 画面への追加順、非対応端末の除外、テストで同じ定義を共有する。
        private val groups = listOf(
            GroupSpec(
                "galaxycamera.category.preview", 10000, R.string.assistant_category_preview,
                listOf(
                    SwitchSpec(ConfigProvider.FPS, R.string.photo_title, R.string.assistant_photo_summary),
                    SwitchSpec(
                        ConfigProvider.LIGHT_PREVIEW,
                        R.string.light_preview_title,
                        R.string.assistant_light_preview_summary,
                    ),
                    SwitchSpec(
                        ConfigProvider.LENS_INDICATOR,
                        R.string.lens_indicator_title,
                        R.string.assistant_lens_indicator_summary,
                    ),
                ),
            ),
            GroupSpec(
                "galaxycamera.category.lens", 10010, R.string.assistant_category_lens,
                listOf(
                    SwitchSpec(
                        ConfigProvider.LENS_MOTION,
                        R.string.lens_motion_title,
                        R.string.assistant_lens_motion_summary,
                    ),
                    SwitchSpec(
                        ConfigProvider.SKIP_TELE_3X,
                        R.string.skip_tele_3x_title,
                        R.string.assistant_skip_tele_3x_summary,
                    ),
                    SwitchSpec(
                        ConfigProvider.MACRO_MODE,
                        R.string.macro_mode_title,
                        R.string.assistant_macro_mode_summary,
                    ),
                    SwitchSpec(ConfigProvider.ANIMATION, R.string.raw_title, R.string.assistant_raw_summary),
                ),
            ),
            GroupSpec(
                "galaxycamera.category.more", 10020, R.string.assistant_category_more,
                listOf(
                    SwitchSpec(ConfigProvider.VIDEO, R.string.video_title, R.string.assistant_video_summary),
                    SwitchSpec(ConfigProvider.LIGHT, R.string.light_title, R.string.assistant_light_summary),
                    SwitchSpec(ConfigProvider.FOCUS, R.string.focus_title, R.string.assistant_focus_summary),
                    SwitchSpec(
                        ConfigProvider.PANEL_LIGHT,
                        R.string.panel_light_title,
                        R.string.assistant_panel_light_summary,
                    ),
                    SwitchSpec(ConfigProvider.CAMERA2, R.string.camera2_title, R.string.assistant_camera2_summary),
                ),
                showApplyHint = true,
            ),
        )

        internal fun visibleGroups(skipTele: Boolean, macro: Boolean = skipTele): List<GroupSpec> =
            if (skipTele && macro) groups else groups.map { group ->
                group.copy(switches = group.switches.filterNot {
                    (!skipTele && it.key == ConfigProvider.SKIP_TELE_3X) ||
                        (!macro && it.key == ConfigProvider.MACRO_MODE)
                })
            }

        internal fun visibleSwitches(ultraTeleSupported: Boolean): List<SwitchSpec> =
            visibleGroups(ultraTeleSupported).flatMap { it.switches }

        @JvmStatic
        @Throws(Exception::class)
        private fun call(target: Any, name: String?, type: Class<*>?, value: Any?) {
            Reflect.method(target.javaClass, name, type)!!.invoke(target, value)
        }
    }
}
