package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.lang.Boolean as JavaBoolean
import java.lang.reflect.Array as ReflectArray
import java.util.ArrayList
import java.util.Arrays
import java.util.Comparator
import java.util.function.ToIntFunction

/** メインスレッドへの予約を一つにまとめ、実行時には最後の読み取りだけを採用する。 */
internal class VideoRestoreQueue(private val post: (Runnable) -> Boolean) {
    private var latest: (() -> Unit)? = null
    private val drain = Runnable {
        val action = synchronized(this) { latest.also { latest = null } }
        action?.invoke()
    }

    @Synchronized
    fun schedule(expected: Int, read: () -> Int?, restore: () -> Unit) {
        val pending = latest != null
        latest = { if (read() == expected) restore() }
        if (!pending && !post(drain)) latest = null
    }
}

/** 通常動画から純正の 120 fps 撮影経路を使う。 */
class VideoModes17(runtime: HostRuntime, hooks: CameraHooks17) {
    private val rt: HostRuntime
    private val camera: CameraHooks17
    private var resolution: Class<*>? = null
    private var commands: Class<*>? = null
    private var setting: Class<*>? = null
    private var features: Class<*>? = null
    private var uhd: Any? = null
    private var uhdCommand: Any? = null
    private var backSetting: Any? = null
    private val restores = VideoRestoreQueue(runtime.main::post)
    private val rawSelection: ThreadLocal<Boolean?> = ThreadLocal<Boolean?>()

    init {
        rt = runtime
        camera = hooks
    }

    @Throws(Exception::class)
    fun install() {
        val l = rt.loader
        resolution = DexSymbols.findClass("l9.a2", false, l)
        commands = DexSymbols.findClass("l9.j0", false, l)
        setting = DexSymbols.findClass("l9.f0", false, l)
        features = DexSymbols.findClass("te.f0", false, l)
        val util = DexSymbols.findClass("te.c0", false, l)
        val commandMap = DexSymbols.findClass("d8.r", false, l)
        uhd = Reflect.value(resolution, "RESOLUTION_3840X2160_120FPS")
        uhdCommand = Reflect.value(commands, "BACK_PRO_CAMCORDER_RESOLUTION_UHD_120")
        backSetting = Reflect.value(setting, "BACK_CAMCORDER_RESOLUTION")
        ModernHook.findAndHookMethod(
            DexSymbols.findClass("com.sec.android.app.camera.Camera", false, l),
            "onResume",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.hasThrowable()) return
                    try {
                        camera.restoreNormalVideoSelection(resolution)
                    } catch (error: Throwable) {
                        rt.fail(error)
                    }
                }
            },
        )
        // onResume より先に始まるセッション初期化にも、解除後の解像度を渡す。
        ModernHook.findAndHookMethod(
            DexSymbols.findClass("vc.j", false, l),
            "d",
            setting,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (
                        p.hasThrowable() ||
                            p.args[0] !== backSetting ||
                            JavaBoolean.TRUE == rawSelection.get() ||
                            !rt.available() ||
                            rt.configured(ConfigProvider.VIDEO) ||
                            camera.busy()
                    )
                        return
                    try {
                        val selected =
                            Reflect.method(resolution!!, "j", Int::class.javaPrimitiveType)!!
                                .invoke(null, p.getResult())
                        val name = selected.toString()
                        if (
                            !java.util.Set.of<String?>(
                                    "RESOLUTION_1920X1080_120FPS",
                                    "RESOLUTION_3840X2160_120FPS",
                                )
                                .contains(name)
                        )
                            return
                        val fallback = Reflect.value(resolution, name.replace("_120FPS", ""))
                        val value: Int = Reflect.call(fallback!!, "e") as Int
                        val previous = p.getResult() as Int
                        val settings = checkNotNull(p.thisObject)
                        p.setResult(value)
                        restores.schedule(
                            previous,
                            read = {
                                if (rt.isRetired || !rt.available() || !rt.guard.allowed() ||
                                    rt.configured(ConfigProvider.VIDEO) || camera.busy()
                                ) null else {
                                    rawSelection.set(true)
                                    try {
                                        Reflect.method(settings.javaClass, "d", setting)!!
                                            .invoke(settings, backSetting) as Int
                                    } catch (error: Throwable) {
                                        rt.fail(error)
                                        null
                                    } finally {
                                        rawSelection.remove()
                                    }
                                }
                            },
                            restore = {
                                rawSelection.set(true)
                                try {
                                    rt.guard.arm()
                                    Reflect.method(settings.javaClass, "V", Int::class.javaPrimitiveType, setting)!!
                                        .invoke(settings, value, backSetting)
                                    rt.report("VIDEO: disabled; restored native 30 fps selection")
                                } catch (error: Throwable) {
                                    rt.fail(error)
                                } finally {
                                    rawSelection.remove()
                                }
                            },
                        )
                    } catch (error: Throwable) {
                        rt.fail(error)
                    }
                }
            },
        )
        val videoMaker =
            DexSymbols.findClass("com.samsung.android.camera.core2.maker.VideoMaker", false, l)
        val highRateMaker =
            DexSymbols.findClass(
                "com.samsung.android.camera.core2.maker.ProSlowMotionVideoMaker",
                false,
                l,
            )
        // 120 fps ではプロ動画のスケジューラを使い、30/60 fps に戻ると純正側で入れ替える。
        ModernHook.findAndHookMethod(
            DexSymbols.findClass("u8.g", false, l),
            "b",
            Int::class.javaPrimitiveType,
            DexSymbols.findClass("z8.e1", false, l),
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (
                        p.hasThrowable() ||
                            p.getResult() !== videoMaker ||
                            p.args[0] as Int != 1 ||
                            !rt.enabled(ConfigProvider.VIDEO)
                    )
                        return
                    try {
                        val selected =
                            Reflect.method(resolution!!, "j", Int::class.javaPrimitiveType)!!
                                .invoke(null, camera.backVideoResolution())
                        if (supported(selected)) {
                            rt.guard.arm()
                            p.setResult(highRateMaker)
                            rt.report("VIDEO: native 120 fps request scheduler selected")
                        }
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        // サイズ計算は純正に任せ、120 fps での準備後に静止画ストリームだけを外す。
        ModernHook.findAndHookMethod(
            DexSymbols.findClass("re.e", false, l),
            "Y0",
            DexSymbols.findClass("l9.x", false, l),
            DexSymbols.findClass("u8.e", false, l),
            DexSymbols.findClass("z8.l0", false, l),
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.hasThrowable() || !rt.enabled(ConfigProvider.VIDEO) || camera.mode() != 1)
                        return
                    try {
                        val selected =
                            Reflect.method(resolution!!, "j", Int::class.javaPrimitiveType)!!
                                .invoke(null, camera.backVideoResolution())
                        if (supported(selected)) {
                            rt.guard.arm()
                            Reflect.field(p.args[2]!!.javaClass, "o")!!.set(p.args[2], null)
                        }
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        for (method in arrayOf<String>("d1", "Z0")) {
            ModernHook.findAndHookMethod(
                util,
                method,
                String::class.java,
                resolution,
                object : ModernHook.Callback() {
                    override fun afterHookedMethod(p: ModernHook.Param) {
                        if (
                            p.hasThrowable() ||
                                !rt.enabled(ConfigProvider.VIDEO) ||
                                ("video" != p.args[0])
                        )
                            return
                        try {
                            if (supported(p.args[1]!!)) {
                                rt.guard.arm()
                                p.setResult(true)
                            }
                        } catch (e: Throwable) {
                            rt.fail(e)
                        }
                    }
                },
            )
        }
        ModernHook.findAndHookMethod(
            util,
            "k0",
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.hasThrowable() || !rt.enabled(ConfigProvider.VIDEO)) return
                    try {
                        val values =
                            ArrayList<Any?>(Arrays.asList<Any?>(*(p.getResult() as Array<Any?>)))
                        for (name in
                            arrayOf<String>(
                                "RESOLUTION_3840X2160_120FPS",
                                "RESOLUTION_1920X1080_120FPS",
                            )) {
                            val value = Reflect.value(resolution, name)
                            if (supported(value!!) && !values.contains(value)) values.add(value)
                        }
                        values.sortWith(
                            Comparator.comparingInt<Any?>(
                                ToIntFunction { v: Any? ->
                                    try {
                                        return@ToIntFunction Reflect.call(v!!, "e") as Int
                                    } catch (e: Exception) {
                                        throw IllegalStateException(e)
                                    }
                                }
                            )
                        )
                        val array = ReflectArray.newInstance(resolution, values.size)
                        for (i in values.indices) ReflectArray.set(
                            array,
                            i,
                            values.get(i),
                        )
                        rt.guard.arm()
                        p.setResult(array)
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            commandMap,
            "e",
            commands,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (
                        p.hasThrowable() ||
                            !rt.enabled(ConfigProvider.VIDEO) ||
                            ("BACK_CAMCORDER_RESOLUTION_MENU" != p.args[0].toString())
                    )
                        return
                    try {
                        if (!supported(uhd!!)) return
                        val next = ArrayList<Any?>(p.getResult() as MutableList<*>?)
                        if (!next.contains(uhdCommand)) next.add(uhdCommand)
                        p.setResult(next)
                    } catch (e: Throwable) {
                        rt.fail(e)
                    }
                }
            },
        )
        ModernHook.findAndHookMethod(
            commandMap,
            "c",
            commands,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (p.args[0] === uhdCommand && camera.mode() == 1) p.setResult(backSetting)
                }
            },
        )
        // 解除後も保存済みの UHD120 は表示できるよう、表示用の対応だけを残す。
        ModernHook.findAndHookMethod(
            commandMap,
            "b",
            Int::class.javaPrimitiveType,
            setting,
            object : ModernHook.Callback() {
                override fun beforeHookedMethod(p: ModernHook.Param) {
                    if (p.args[0] as Int == 3 && p.args[1] === backSetting) p.setResult(uhdCommand)
                }
            },
        )
        val ratio = DexSymbols.findClass("g9.p", false, l)
        val mapping = DexSymbols.findClass("g9.q", false, l)
        ModernHook.findAndHookMethod(
            mapping,
            "g",
            ratio,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            object : ModernHook.Callback() {
                override fun afterHookedMethod(p: ModernHook.Param) {
                    if (
                        camera.mode() == 1 &&
                            "RATIO_16X9_UHD_120FPS" == p.args[0].toString() &&
                            !(p.args[2] as Boolean)
                    )
                        p.setResult(uhdCommand)
                }
            },
        )
        rt.onChanged(
            Runnable {
                try {
                    // 通常動画のキャッシュは写真・プロ・スローモーションとは独立している。
                    for (contract in
                        arrayOf<Array<String?>?>(
                            arrayOf<String?>("a", "s"),
                            arrayOf<String?>("g", "y"),
                        )) {
                        synchronized(Reflect.get(util, contract!![0])!!) {
                            Reflect.field(util, contract!![1])!!.set(null, null)
                        }
                    }
                } catch (e: Throwable) {
                    rt.fail(e)
                }
            }
        )
    }

    @Throws(Exception::class)
    private fun supported(value: Any): Boolean {
        // 通常動画でコマンドが揃う二つの解像度だけを追加する。
        if (
            !java.util.Set.of<String?>("RESOLUTION_3840X2160_120FPS", "RESOLUTION_1920X1080_120FPS")
                .contains(value.toString())
        )
            return false
        val raw = Reflect.method(features!!, "a", resolution)!!.invoke(null, value)
        if (raw !is MutableMap<*, *> || !raw.get("value").toString().toBoolean()) return false
        val modes = raw.get("supported-mode").toString()
        return Arrays.asList<String?>(*TextCompatibility.split(modes, "\\s*,\\s*"))
            .contains("pro_video") ||
            Arrays.asList<String?>(*TextCompatibility.split(modes, "\\s*,\\s*")).contains("video")
    }
}
