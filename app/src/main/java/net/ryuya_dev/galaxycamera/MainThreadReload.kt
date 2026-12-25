package net.ryuya_dev.galaxycamera

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 退役は未着手のときだけ拒否できる。再接続は待ち時間が過ぎても予約を残す。 */
internal object MainThreadReload {
    private const val TIMEOUT_MS = 750L

    fun retire(main: Handler, action: () -> Boolean): Boolean =
        if (Looper.myLooper() === main.looper) action() else retire(main::post, TIMEOUT_MS, action)

    internal fun retire(post: (Runnable) -> Boolean, timeoutMs: Long, retire: () -> Boolean): Boolean {
        val state = AtomicInteger(WAITING)
        val complete = CountDownLatch(1)
        var result = false
        var failure: Throwable? = null
        if (!post {
                if (!state.compareAndSet(WAITING, RUNNING)) return@post
                try {
                    result = retire()
                } catch (error: Throwable) {
                    failure = error
                } finally {
                    complete.countDown()
                }
            }) return false
        var interrupted = false
        try {
            val completed = try {
                complete.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                interrupted = true
                false
            }
            if (!completed) {
                if (state.compareAndSet(WAITING, CANCELLED)) return false
                // 退役開始後に拒否すると旧世代だけが無効になるため、処理の完了を待つ。
                while (complete.count != 0L) {
                    try {
                        complete.await()
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
            }
            failure?.let { throw it }
            return result
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    enum class Reconnect { COMPLETED, DEFERRED, REJECTED }

    fun reconnect(main: Handler, current: () -> Boolean, action: () -> Unit): Reconnect =
        reconnect(
            post = { task ->
                if (Looper.myLooper() === main.looper) {
                    task.run()
                    true
                } else main.post(task)
            },
            current = current,
            action = action,
        )

    internal fun reconnect(
        post: (Runnable) -> Boolean,
        current: () -> Boolean,
        timeoutMs: Long = TIMEOUT_MS,
        action: () -> Unit,
    ): Reconnect {
        val complete = CountDownLatch(1)
        val started = AtomicBoolean()
        val task = Runnable {
            if (!started.compareAndSet(false, true)) return@Runnable
            try {
                if (current()) action()
            } finally {
                complete.countDown()
            }
        }
        if (!post(task)) return Reconnect.REJECTED
        val done = try {
            complete.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        // 予約済みの同じ処理を残す。再投稿による二重登録は行わない。
        return if (done) Reconnect.COMPLETED else Reconnect.DEFERRED
    }

    private const val WAITING = 0
    private const val RUNNING = 1
    private const val CANCELLED = 2
}
