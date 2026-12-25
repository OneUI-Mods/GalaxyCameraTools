package net.ryuya_dev.galaxycamera.compat

import java.util.concurrent.Executor

/** 解析・圧縮・リセットを直列化する。解析中は他の対象の読み出しを妨げない。 */
internal class BindingCache(
    private val worker: Executor,
    private val notifyReady: () -> Unit,
) {
    data class Snapshot(
        val generation: String,
        val state: String,
        val unresolved: Int,
        val bytes: ByteArray?,
    )

    private var epoch = 0L
    private var resetting = false
    private var resetFailed = false
    private val results = mutableMapOf<String, Snapshot>()
    private val pending = mutableMapOf<String, String>()

    @Synchronized
    fun status(): Pair<Boolean, Map<String, Snapshot>> =
        (resetting || pending.isNotEmpty()) to results.toMap()

    @Synchronized
    fun request(
        target: String,
        generation: String,
        paths: List<String>,
        explore: () -> GenerationStore.Result,
    ): Snapshot? {
        results[target]?.takeIf { it.generation == generation }?.let { return it }
        if (pending[target] == generation) return null
        val requestedEpoch = epoch
        results.remove(target)
        pending[target] = generation
        fun current() = epoch == requestedEpoch && pending[target] == generation
        worker.execute {
            if (!synchronized(this) { current() }) return@execute
            var snapshot = Snapshot(generation, "failed", 0, null)
            try {
                check(!resetFailed)
                val result = explore()
                val values = result.bindings.toMutableMap()
                DexRuntimeCache.putList(values, "paths", paths)
                val bytes = GenerationStore.encode(result.copy(bindings = values))
                check(bytes.size <= 512 * 1024)
                snapshot = Snapshot(generation, result.state, result.bindings.values.count { it == null }, bytes)
            } catch (_: Exception) {
                // ディレクトリ作成、ロック、書き込み、圧縮の失敗も完了として通知する。
            } catch (_: LinkageError) {
                snapshot = snapshot.copy(state = "native-unavailable")
            } finally {
                val published = synchronized(this) {
                    if (!current()) false else {
                        results[target] = snapshot
                        pending.remove(target)
                        true
                    }
                }
                if (published) runCatching(notifyReady)
            }
        }
        return null
    }

    /** 以前の要求を即座に無効にし、既に実行中の書き込みが終わってから消去する。 */
    @Synchronized
    fun reset(clear: () -> Unit) {
        val requestedEpoch = ++epoch
        pending.clear()
        results.clear()
        resetting = true
        worker.execute {
            val failed = runCatching(clear).isFailure
            synchronized(this) {
                if (epoch != requestedEpoch) return@execute
                resetFailed = failed
                resetting = false
            }
            runCatching(notifyReady)
        }
    }

    /** 外部探索の取得・確定と消去を排他にし、消去待ちの間は古いトークンを受け付けない。 */
    @Synchronized
    fun <T> feature(action: () -> T): T? =
        if (resetting || resetFailed) null else action()
}
