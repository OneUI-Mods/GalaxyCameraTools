package net.ryuya_dev.galaxycamera

import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.*
import org.junit.Test

class ReloadAndHooksTest {
    @Test
    fun timedOutRetirementCannotRunLater() {
        val tasks = ArrayDeque<Runnable>()
        assertFalse(MainThreadReload.retire(tasks::add, 0) { error("退役済みになってはいけない") })
        tasks.removeFirst().run()
    }

    @Test
    fun reconnectSurvivesTheDefaultTimeoutExactlyOnce() {
        val tasks = ArrayDeque<Runnable>()
        var installs = 0
        val result = MainThreadReload.reconnect(tasks::add, { true }) { installs++ }
        assertEquals(MainThreadReload.Reconnect.DEFERRED, result)
        assertEquals(0, installs)
        val task = tasks.single()
        repeat(2) { task.run() }
        assertEquals(1, installs)
    }

    @Test
    fun staleAndRejectedReconnectsCannotInstall() {
        val tasks = ArrayDeque<Runnable>()
        var generation = 1
        val result = MainThreadReload.reconnect(tasks::add, { generation == 1 }, 0) { fail() }
        assertEquals(MainThreadReload.Reconnect.DEFERRED, result)
        generation++
        tasks.single().run()
        assertEquals(MainThreadReload.Reconnect.REJECTED,
            MainThreadReload.reconnect({ false }, { true }, 0) { fail() })
        assertEquals(MainThreadReload.Reconnect.COMPLETED,
            MainThreadReload.reconnect({ it.run(); true }, { true }, 0) { generation++ })
        assertEquals(3, generation)
    }

    @Test
    fun onlyTheFirstArgumentWriteAllocatesAndNullIsPreserved() {
        val original = listOf("key", 1)
        val args = HookArguments(original)
        assertEquals(1, args[1])
        assertNull(args.replacement)
        args[1] = null
        assertNull(args[1])
        val copy = requireNotNull(args.replacement)
        args[0] = "updated"
        assertSame(copy, args.replacement)
        assertArrayEquals(arrayOf("updated", null), copy)
        assertEquals(listOf("key", 1), original)
    }

    @Test
    fun unchangedTorchStateNotifiesOnLeaseRecovery() {
        val lease = CameraLightLease()
        assertTrue(lease.update(true, true, 100))
        assertFalse(lease.update(true, true, 200))
        assertTrue(lease.active(3199))
        assertFalse(lease.active(3200))
        assertTrue(lease.update(true, true, 3200))
        assertFalse(lease.update(true, true, 3201))
        assertTrue(lease.update(false, true, 3202))
        assertFalse(lease.enabled)
        assertFalse(lease.update(false, false, 7000))
    }

    @Test
    fun delayedRestoreRespectsNewUserSelectionAndLatestRequest() {
        val tasks = ArrayDeque<Runnable>()
        val queue = VideoRestoreQueue(tasks::add)
        var value = 120
        queue.schedule(120, { value }) { fail("変更後に古い設定を書き戻した") }
        value = 60
        tasks.removeFirst().run()
        queue.schedule(120, { 120 }) { fail("古い予約が残っている") }
        queue.schedule(60, { value }) { value = 30 }
        tasks.single().run()
        assertEquals(30, value)
    }

    @Test
    fun rejectedZoomPostFailsOnceOnFirstOrSubsequentRequest() {
        for (rejectAt in 1..2) {
            val tasks = ArrayDeque<Runnable>()
            val failures = mutableListOf<Exception?>()
            var posts = 0
            lateinit var queue: ZoomRequestQueue
            queue = ZoomRequestQueue(
                ZoomRequestQueue.postingExecutor { ++posts != rejectAt && tasks.add(it) },
                { queue.submit(2000, true) },
                { fail("投稿拒否後の完了通知") },
                { failures.add(it) },
            )
            queue.submit(1000, false)
            tasks.removeFirstOrNull()?.run()
            queue.submit(3000, true)
            assertTrue(failures.single() is RejectedExecutionException)
            assertTrue(tasks.isEmpty())
            assertEquals(rejectAt, posts)
        }
    }
}
