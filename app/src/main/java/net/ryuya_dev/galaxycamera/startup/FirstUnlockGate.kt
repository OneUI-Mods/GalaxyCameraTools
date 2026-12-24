package net.ryuya_dev.galaxycamera.startup

import android.content.Context
import android.util.Log
import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.UnlockGate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 初回のロック解除までユーザー領域に依存する初期化を待つ。 */
internal class FirstUnlockGate {
    private val waiting = AtomicBoolean()
    private val cancelled = AtomicBoolean()
    private val pending = AtomicReference<CancelHandle>(CancelHandle.NO_OP)

    fun run(context: Context, ready: () -> Unit) {
        if (cancelled.get()) return
        val host = context.applicationContext ?: context
        if (UnlockGate.isUnlocked(host)) {
            ready()
            return
        }
        if (!waiting.compareAndSet(false, true)) return
        val handle = UnlockGate.whenUnlocked(host) {
            if (cancelled.get()) return@whenUnlocked
            // ブロードキャスト経由の呼び出しはフックの例外保護の対象外。
            try {
                ready()
            } catch (error: Throwable) {
                Log.e("FirstUnlockGate", "Deferred initialization stopped", error)
            }
        }
        pending.set(handle)
        // 登録完了前に退避が始まった場合も、取得したレシーバーを解除する。
        if (cancelled.get()) cancel()
    }

    fun cancel() {
        cancelled.set(true)
        pending.getAndSet(CancelHandle.NO_OP).cancel()
    }
}
