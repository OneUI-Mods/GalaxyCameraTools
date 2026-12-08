package net.ryuya_dev.galaxycamera

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.Trace
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.reflect.Modifier

/** Removes empty registrations from Samsung Camera's foreground lifecycle observer. */
internal class CameraResumeReceivers(private val runtime: HostRuntime) {
    fun install(camera: Class<*>) {
        val observer = DexSymbols.findClass("w7.j", false, runtime.loader)
        check(Activity::class.java.isAssignableFrom(camera) && observer.classLoader === camera.classLoader)
        val owner = observer.declaredFields.single {
            it.type == camera && !Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }
        val resume = observer.declaredMethods.single {
            it.name == "onResume" && it.parameterTypes.singleOrNull()?.name == "androidx.lifecycle.LifecycleOwner" &&
                it.returnType == Void.TYPE && !Modifier.isStatic(it.modifiers)
        }
        val parameters = arrayOf(BroadcastReceiver::class.java, IntentFilter::class.java)
        val wrapper = ContextWrapper::class.java
        val registerReceiver = listOf(
            wrapper.getDeclaredMethod("registerReceiver", *parameters),
            wrapper.getDeclaredMethod("registerReceiver", *parameters, Int::class.javaPrimitiveType),
        )
        check(registerReceiver.all { it.returnType == Intent::class.java && !Modifier.isStatic(it.modifiers) })
        // The scope is the stock observer on the camera's main thread, never another caller.
        val registeringFor = ThreadLocal<Activity>()
        val registrations = ArrayList<ModernHook.Handle>(3)
        try {
            registrations += ModernHook.aroundMethod(resume) { chain ->
                val activity = owner.get(chain.thisObject) as? Activity
                if (activity?.javaClass !== camera || activity.intent?.action != Intent.ACTION_MAIN ||
                    Looper.myLooper() !== Looper.getMainLooper() || !runtime.guard.allowed()
                ) {
                    return@aroundMethod chain.proceed()
                }
                // Android 15/16 の単独有効化経路でもクラッシュ保護を有効にする。
                runtime.guard.arm()
                val previous = registeringFor.get()
                registeringFor.set(activity)
                Trace.beginSection("GalaxyCameraTools camera resume receivers")
                try {
                    chain.proceed()
                } finally {
                    Trace.endSection()
                    if (previous == null) registeringFor.remove() else registeringFor.set(previous)
                }
            }
            for (method in registerReceiver) {
                registrations += ModernHook.aroundMethod(method) { chain ->
                    val activity = registeringFor.get()
                    val filter = chain.args[1] as? IntentFilter
                    if (activity != null && chain.thisObject === activity && chain.args[0] is BroadcastReceiver &&
                        filter != null && filter.countActions() == 0 && filter.countCategories() == 0 &&
                        filter.countDataSchemes() == 0 && filter.countDataTypes() == 0 &&
                        filter.countDataAuthorities() == 0 && filter.countDataPaths() == 0 &&
                        filter.countDataSchemeSpecificParts() == 0
                    ) {
                        // The resolver has no action, MIME type or scheme under which to index
                        // this filter. Filters containing real shutdown, Knox and camera events
                        // still take the stock path, including all of their original flags.
                        return@aroundMethod null
                    }
                    chain.proceed()
                }
            }
        } catch (error: Throwable) {
            registrations.forEach(ModernHook.Handle::unhook)
            throw error
        }
        ModernHook.log("CAMERA_RESUME_RECEIVERS_READY")
    }
}
