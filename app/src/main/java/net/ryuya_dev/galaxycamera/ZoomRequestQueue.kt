package net.ryuya_dev.galaxycamera

import java.util.concurrent.Executor
import java.util.function.Consumer
import kotlin.jvm.Synchronized

/** 未反映の要求は一件にまとめ、投稿拒否時は一度だけ失敗を通知する。 */
class ZoomRequestQueue(
    executor: Executor,
    writer: ZoomRequestQueue.Writer,
    completed: Runnable,
    failed: Consumer<Exception?>,
) {
    fun interface Writer {
        @Throws(Exception::class) fun apply(value: Int)
    }

    private val executor: Executor
    private val drainTask: Runnable = Runnable { this.drain() }
    private val writer: ZoomRequestQueue.Writer
    private val completed: Runnable
    private val failed: Consumer<Exception?>
    private var latest: Int = 0
    private var revision: Long = 0
    private var scheduled: Boolean = false
    private var cancelled: Boolean = false
    private var finishRequested: Boolean = false

    init {
        this.executor = executor
        this.writer = writer
        this.completed = completed
        this.failed = failed
    }

    @Synchronized
    fun submit(value: Int, finish: Boolean) {
        if (cancelled) return
        latest = value
        revision++
        finishRequested = finish
        if (!scheduled) {
            scheduled = true
            scheduleDrain()
        }
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        scheduled = false
    }

    private fun scheduleDrain() {
        try {
            executor.execute(drainTask)
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            if (cancelled) return
            cancel()
            failed.accept(error)
        }
    }

    companion object {
        internal fun postingExecutor(post: (Runnable) -> Boolean) = Executor { task ->
            if (!post(task)) throw java.util.concurrent.RejectedExecutionException("Zoom handler stopped")
        }
    }

    private fun drain() {
        val value: Int
        val version: Long
        synchronized(this) {
            if (cancelled) return
            value = latest
            version = revision
        }
        try {
            writer.apply(value)
        } catch (error: Exception) {
            synchronized(this) {
                if (cancelled) return
                cancel()
            }
            failed.accept(error)
            return
        }
        val finish: Boolean
        synchronized(this) {
            if (cancelled) return
            if (version != revision) {
                scheduleDrain()
                return
            }
            scheduled = false
            finish = finishRequested
            if (finish) cancelled = true
        }
        if (finish) completed.run()
    }
}
