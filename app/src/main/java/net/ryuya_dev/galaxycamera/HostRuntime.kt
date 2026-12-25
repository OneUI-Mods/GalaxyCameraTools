package net.ryuya_dev.galaxycamera

import android.content.Context
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.net.Uri
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import android.os.Process
import net.ryuya_dev.galaxycamera.compat.DexRuntimeCache
import net.ryuya_dev.galaxycamera.compat.DexSymbols
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField

/** ホストごとに設定の読み込みを集約し、フレームごとのコールバックでは Binder 通信を行わない。 */
class HostRuntime(c: Context, l: ClassLoader) {
    @JvmField val context: Context
    @JvmField val loader: ClassLoader
    @JvmField val main: Handler = Handler(Looper.getMainLooper())
    @JvmField val worker: Handler
    @JvmField val guard: CrashGuard
    @Volatile private var options: Bundle? = Bundle.EMPTY
    @Volatile private var failed: Boolean = false
    private val changed: CopyOnWriteArrayList<Runnable?> = CopyOnWriteArrayList<Runnable?>()
    private var lastStatus: String = ""
    private val submittedStatus: AtomicReference<String?> = AtomicReference<String?>("")
    @Volatile private var available: Boolean = false
    private val thread = HandlerThread("GalaxyCameraTools", Process.THREAD_PRIORITY_BACKGROUND)
    private val workerActivity = ReentrantLock()
    private val observers = ArrayList<ContentObserver>()
    private val readiness = ArrayList<() -> Boolean>()
    private val cleanup = ArrayList<() -> Unit>()
    private var observing: Boolean = false
    @Volatile private var retired = false
    val isRetired: Boolean get() = retired

    fun onReloadReady(test: () -> Boolean) { readiness.add(test) }
    fun onRetire(action: () -> Unit) { cleanup.add(action) }

    @Synchronized
    fun observe(uri: Uri, action: () -> Unit) {
        if (retired) return
        val observer = object : ContentObserver(worker) {
            override fun onChange(own: Boolean) {
                if (!retired) action()
            }
        }
        context.contentResolver.registerContentObserver(uri, false, observer)
        observers.add(observer)
    }

    fun prepareRetirement(save: () -> Unit): Boolean {
        if (!workerActivity.tryLock()) return false
        return try {
            if (!DexRuntimeCache.canRetire() || !readiness.all { it() }) return false
            save()
            retired = true
            true
        } finally {
            workerActivity.unlock()
        }
    }

    fun finishRetirement() {
        worker.removeCallbacksAndMessages(null)
        main.removeCallbacksAndMessages(null)
        thread.quit()
        for (observer in observers) {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
                .onFailure { ModernHook.log("Camera observer cleanup failed: ${it.javaClass.simpleName}") }
        }
        observers.clear()
        changed.clear()
        cleanup.asReversed().forEach { runCatching(it) }
        cleanup.clear()
        guard.retire()
    }
    private val retries = ConfigurationRetries()
    private val retry = Runnable { load() }

    init {
        context = c
        DexSymbols.configure(c)
        loader = l
        thread.start()
        worker = object : Handler(thread.looper) {
            override fun dispatchMessage(message: Message) {
                workerActivity.withLock {
                    if (!retired) super.dispatchMessage(message)
                }
            }
        }
        guard = CrashGuard(c)
        // 最初のプレビュー要求に間に合うよう、初回だけ同期で読み込み、再試行は非同期で行う。
        load()
    }

    fun available(): Boolean {
        return available
    }

    @Synchronized
    private fun load() {
        if (retired) return
        try {
            val b = context.getContentResolver().call(ConfigProvider.URI!!, "get", null, null)
            checkNotNull(b) { "Missing configuration" }
            DexSymbols.onProviderVisible(context)
            options = b
            val resetToken = b.getString("reset", "")
            guard.reset(resetToken)
            CrashGuard.syncStartupResetEpoch(context, resetToken)
            if (!observing) {
                observe(requireNotNull(ConfigProvider.URI), ::load)
                observing = true
            }
            worker.removeCallbacks(retry)
            retries.succeeded()
            available = true
            for (listener in changed) main.post(listener!!)
            if (!lastStatus.isEmpty()) sendStatus(lastStatus)
        } catch (e: RuntimeException) {
            available = false
            // ホストからプロバイダが見えない場合は可視性を要求し、ワーカーで再試行する。
            val delay = retries.nextDelay()
            if (delay != null) {
                requestConfigurationAccess(context)
                worker.removeCallbacks(retry)
                worker.postDelayed(retry, delay)
            } else ModernHook.log("Settings unavailable: " + e.javaClass.getSimpleName())
        }
    }

    fun enabled(key: String?): Boolean {
        return !retired && available && !failed && guard.allowed() && options!!.getBoolean(key, false)
    }

    fun configured(key: String?): Boolean {
        return available && options!!.getBoolean(key, false)
    }

    fun onChanged(listener: Runnable?) {
        changed.add(listener)
    }

    fun report(status: String) {
        if (retired || status == submittedStatus.getAndSet(status)) return
        worker.post(
            Runnable {
                if (status == lastStatus) return@Runnable
                lastStatus = status
                if (available) sendStatus(status)
            },
        )
    }

    private fun sendStatus(status: String?) {
        try {
            context.getContentResolver().call(ConfigProvider.URI!!, "status", status, null)
        } catch (ignored: RuntimeException) {}
    }

    fun fail(error: Throwable) {
        failed = true
        report("ERROR: " + error.javaClass.getSimpleName())
        ModernHook.log("Feature disabled in this process: " + error)
    }

    fun ready() {
        report(if (guard.allowed()) "READY" else "BLOCKED: crash protection")
    }
}
