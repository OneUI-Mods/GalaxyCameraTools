package net.ryuya_dev.galaxycamera

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import dev.ryuya.xposedkit.HookTransaction
import net.ryuya_dev.galaxycamera.compat.DexKitConfig
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal object CameraShutterSoundMenu {
    /**
     * シャッター音メニュー表示と強制シャッター音抑止フックを登録する。
     * 介入前に [onArm] を呼び出し、Android 15/16 経路でもクラッシュ保護を有効化する。
     */
    fun install(
        loader: ClassLoader,
        binding: DexSymbols.ShutterMenu,
        enabled: () -> Boolean,
        onArm: () -> Unit = {},
    ) {
        val (getter, menu) = bind(loader, binding)
        val forceCheck = binding.forceOwner?.let {
            val audio = Class.forName(it, false, loader)
            check(audio.classLoader === getter.declaringClass.classLoader)
            audio.getDeclaredMethod(requireNotNull(binding.forceGetter), Context::class.java).also { method ->
                check(method.returnType == Boolean::class.javaPrimitiveType && Modifier.isStatic(method.modifiers))
            }
        }
        val resume = binding.audioOwner?.let {
            val audio = Class.forName(it, false, loader)
            check(audio.classLoader === getter.declaringClass.classLoader)
            audio.getDeclaredMethod("onResume", loader.loadClass("androidx.lifecycle.LifecycleOwner")).also { method ->
                check(method.returnType == Void.TYPE && !Modifier.isStatic(method.modifiers))
            }
        }
        val regionFlags = if (resume != null) {
            listOf("IS_COUNTRY_JAPAN", "IS_COUNTRY_KOREA").map { enumValue(menu.javaClass, it) }
        } else emptyList()
        val withinAudioResume = ThreadLocal<Boolean>()
        val transaction = HookTransaction()
        fun hook(method: Method, around: ModernHook.Around) {
            transaction.addCleanup(ModernHook.aroundMethod(method, around)::unhook)
        }
        try {
            hook(getter) { chain ->
                val flag = chain.args.singleOrNull()
                when {
                    flag === menu && enabled() -> {
                        onArm()
                        true
                    }
                    withinAudioResume.get() == true && regionFlags.any { it === flag } -> false
                    else -> chain.proceed()
                }
            }
            if (forceCheck != null) {
                hook(forceCheck) { chain ->
                    if (enabled()) {
                        onArm()
                        false
                    } else {
                        chain.proceed()
                    }
                }
            } else if (resume != null) {
                val read = Settings.System::class.java.getDeclaredMethod(
                    "getInt", ContentResolver::class.java, String::class.java, Int::class.javaPrimitiveType,
                )
                check(read.returnType == Int::class.javaPrimitiveType && Modifier.isStatic(read.modifiers))
                hook(read) { chain ->
                    if (withinAudioResume.get() == true && chain.args[1] == DexKitConfig.FORCED_SHUTTER_SETTING) {
                        0
                    } else chain.proceed()
                }
                hook(resume) { chain ->
                    if (!enabled()) return@hook chain.proceed()
                    onArm()
                    val previous = withinAudioResume.get()
                    withinAudioResume.set(true)
                    try {
                        chain.proceed()
                    } finally {
                        if (previous == null) withinAudioResume.remove() else withinAudioResume.set(previous)
                    }
                }
                ModernHook.deoptimize(resume)
            }
            transaction.commit()
        } catch (failure: Throwable) {
            transaction.rollback()
            throw failure
        }
        ModernHook.log("SHUTTER_SOUND_MENU_READY forcedOverride=" + (forceCheck != null || resume != null))
    }

    fun bind(loader: ClassLoader, binding: DexSymbols.ShutterMenu): Pair<Method, Any> {
        val owner = Class.forName(binding.owner, false, loader)
        val feature = Class.forName(binding.flagType, false, loader)
        check(feature.isEnum && owner.classLoader === feature.classLoader)
        val getter = owner.getDeclaredMethod(binding.getter, feature)
        check(getter.returnType == Boolean::class.javaPrimitiveType && Modifier.isStatic(getter.modifiers))
        return getter to enumValue(feature, DexKitConfig.SHUTTER_SOUND_FLAG)
    }

    private fun enumValue(feature: Class<*>, name: String): Any {
        val field = feature.getDeclaredField(name)
        check(field.type == feature && field.isEnumConstant && Modifier.isStatic(field.modifiers))
        return checkNotNull(field.get(null))
    }
}
