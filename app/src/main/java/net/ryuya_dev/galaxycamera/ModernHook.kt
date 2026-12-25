package net.ryuya_dev.galaxycamera

import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import dev.ryuya.xposedkit.HookTransaction
import dev.ryuya.xposedkit.HotReloadGate
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import net.ryuya_dev.galaxycamera.compat.compatibleDeclaredMethod
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Executable
import java.lang.reflect.Method

/** 引数の読み取りは元のリストを参照し、最初の書き換え時だけ配列を確保する。 */
class HookArguments(private val original: List<Any?>) : AbstractList<Any?>() {
    internal var replacement: Array<Any?>? = null
        private set

    override val size: Int get() = original.size

    override fun get(index: Int): Any? {
        val copy = replacement
        return if (copy == null) original[index] else copy[index]
    }

    operator fun set(index: Int, value: Any?) {
        val copy = replacement ?: original.toTypedArray().also { replacement = it }
        copy[index] = value
    }
}

/** Xposed API 102 のインターセプターチェーンと最適化解除を管理する。 */
object ModernHook {
    @Volatile private var module: XposedModule? = null
    @Volatile private var deoptSession: AutoDeoptSession? = null
    private val hotReloadGate = HotReloadGate { error ->
        log("Hot reload cleanup failed: ${error.javaClass.simpleName}")
    }
    val isRetired: Boolean get() = hotReloadGate.isRetired

    private object RetireDeclined : RuntimeException(null, null, false, false)

    fun tryRetire(retire: () -> Boolean): Boolean {
        return try {
            hotReloadGate.tryRetire {
                // 保存処理が正常に戻ると退避が確定するため、拒否時だけ専用の例外で中断する。
                if (!retire()) throw RetireDeclined
            }
        } catch (_: RetireDeclined) {
            false
        }
    }

    @JvmStatic
    fun attach(value: XposedModule) {
        check(value.apiVersion >= XposedInterface.API_102) { "Xposed API 102 is required" }
        module = value
        hotReloadGate.track()
    }

    @Synchronized
    internal fun beginDeoptSession(loader: ClassLoader, feature: String): AutoDeoptSession {
        retireDeoptSession()
        val activeModule = requireModule()
        return AutoDeoptSession(
            module = activeModule,
            loader = loader,
            moduleInfo = activeModule.moduleApplicationInfo,
            moduleVersion = BuildConfig.VERSION_CODE,
            feature = feature,
            logTag = "GalaxyCameraTools",
            onDiagnostic = { _, message -> log("AUTO_DEOPT $message") },
            onError = { message, error -> log("AUTO_DEOPT_ERR $message: ${error.javaClass.simpleName}") },
        ).also { deoptSession = it }
    }

    @Synchronized
    internal fun retireDeoptSession() {
        deoptSession?.requestRetire()
        deoptSession = null
    }

    @JvmStatic fun apiVersion(): Int = requireModule().apiVersion

    @JvmStatic
    fun frameworkDescription(): String =
        requireModule().let {
            "${it.frameworkName} ${it.frameworkVersion}"
        }

    @JvmStatic
    @Throws(ClassNotFoundException::class)
    fun findClass(name: String, loader: ClassLoader?): Class<*> =
        DexSymbols.findClass(name, false, loader)

    @JvmStatic
    fun findAndHookMethod(owner: Class<*>, name: String, vararg signature: Any?): Handle {
        val callback =
            signature.lastOrNull() as? Callback
                ?: throw IllegalArgumentException("Last argument must be a callback")
        val parameters = Array(signature.size - 1) { signature[it] as Class<*> }
        try {
            val method = owner.compatibleDeclaredMethod(name, *parameters)
            method.isAccessible = true
            return hookMethod(method, callback)
        } catch (error: NoSuchMethodException) {
            throw IllegalStateException("${owner.name}#$name signature changed", error)
        }
    }

    @JvmStatic
    fun hookMethod(executable: Executable, callback: Callback): Handle {
        return aroundMethod(executable) { chain ->
            val param = Param(chain)
            callback.before(param)
            param.proceed(chain)
            callback.after(param)
            param.resultOrThrow()
        }
    }

    fun interface Around {
        @Throws(Throwable::class) fun run(chain: XposedInterface.Chain): Any?
    }

    private val registration = ThreadLocal<HookTransaction>()

    /** 一機能の登録が途中で失敗した場合、その機能の登録分だけを取り消す。 */
    internal fun registerFeature(name: String, install: () -> Unit): Boolean {
        val transaction = HookTransaction()
        check(registration.get() == null)
        registration.set(transaction)
        return try {
            install()
            transaction.commit()
            true
        } catch (error: Throwable) {
            transaction.rollback()
            log("Feature unavailable: $name (${error.javaClass.simpleName})")
            false
        } finally {
            registration.remove()
        }
    }

    @JvmStatic
    fun aroundMethod(executable: Executable, around: Around): Handle {
        val handle =
            requireModule()
                .hook(executable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> hotReloadGate.invoke(chain) { around.run(chain) } }
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        val installed = Handle { if (active.compareAndSet(true, false)) handle.unhook() }
        registration.get()?.addCleanup(installed::unhook)
        if (executable is Method) deoptSession?.record(executable)
        return installed
    }

    @JvmStatic
    fun hookAllConstructors(owner: Class<*>, callback: Callback): List<Handle> {
        val transaction = HookTransaction()
        try {
            val installed = owner.declaredConstructors.map { constructor ->
                constructor.isAccessible = true
                hookMethod(constructor, callback).also { transaction.addCleanup(it::unhook) }
            }
            transaction.commit()
            return installed
        } catch (error: Throwable) {
            transaction.rollback()
            when (error) {
                is RuntimeException -> throw error
                is Error -> throw error
                else -> throw IllegalStateException(error)
            }
        }
    }

    @JvmStatic
    fun deoptimize(executable: Executable): Boolean {
        val session = deoptSession ?: return requireModule().deoptimize(executable)
        return session.deoptimizeSync(listOf(executable)) > 0
    }

    @JvmStatic
    fun log(message: String) {
        module?.log(Log.INFO, "GalaxyCameraTools", message)
    }

    fun interface Handle {
        fun unhook()
    }

    abstract class Callback {
        @Throws(Throwable::class) protected open fun beforeHookedMethod(param: Param) {}

        @Throws(Throwable::class) protected open fun afterHookedMethod(param: Param) {}

        internal fun before(param: Param) = beforeHookedMethod(param)

        internal fun after(param: Param) = afterHookedMethod(param)
    }

    class Param(chain: XposedInterface.Chain) {
        @JvmField val thisObject: Any? = chain.thisObject
        @JvmField val args = HookArguments(chain.args)
        private var result: Any? = null
        private var throwable: Throwable? = null
        private var returnEarly = false
        private var extras: MutableMap<String, Any?>? = null

        fun hasThrowable(): Boolean = throwable != null

        fun getResult(): Any? = result

        fun setResult(value: Any?) {
            result = value
            throwable = null
            returnEarly = true
        }

        fun setObjectExtra(key: String, value: Any?) {
            val values = extras ?: mutableMapOf<String, Any?>().also { extras = it }
            values[key] = value
        }

        fun getObjectExtra(key: String): Any? = extras?.get(key)

        internal fun proceed(chain: XposedInterface.Chain) {
            if (returnEarly) return
            try {
                val changed = args.replacement
                result = if (changed == null) chain.proceed() else chain.proceed(changed)
            } catch (error: Throwable) {
                throwable = error
            }
        }

        internal fun resultOrThrow(): Any? {
            throwable?.let { throw it }
            return result
        }
    }

    @JvmStatic
    private fun requireModule(): XposedModule =
        checkNotNull(module) { "Modern Xposed module is not attached" }
}
