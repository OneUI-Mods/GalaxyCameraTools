package net.ryuya_dev.galaxycamera.compat

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class BindingCacheTest {
    private val tasks = ArrayDeque<Runnable>()
    private var notifications = 0
    private val cache = BindingCache(Executor { tasks.add(it) }) { notifications++ }

    private fun request(target: String, generation: String, result: String = "ready") =
        cache.request(target, generation, listOf("/$target.apk")) {
            GenerationStore.Result(result, mapOf("C:class" to generation))
        }

    @Test
    fun compressedResultsAreIndependentAndReusedOnlyWithinOneGeneration() {
        assertNull(request("camera", "first"))
        assertNull(request("camera", "first"))
        assertNull(request("panel", "other"))
        assertEquals(2, tasks.size)
        tasks.removeFirst().run()
        val first = requireNotNull(request("camera", "first"))
        assertSame(first.bytes, request("camera", "first")!!.bytes)
        val values = GenerationStore.decode(first.bytes!!).bindings
        assertEquals("first", values["C:class"])
        assertEquals(listOf("/camera.apk"), DexRuntimeCache.list(values, "paths"))
        assertNull(request("panel", "other"))
        tasks.removeFirst().run()
        assertNull(request("camera", "second"))
        assertEquals("other", request("panel", "other")!!.generation)
        tasks.removeFirst().run()
        assertNotSame(first.bytes, request("camera", "second")!!.bytes)
        assertEquals(3, notifications)
        assertFalse(cache.status().first)
    }

    @Test
    fun corruptIsTransportableAndDoesNotDisableAnotherFeature() {
        val corrupt = GenerationStore.Result("corrupt")
        assertEquals(corrupt, GenerationStore.decode(GenerationStore.encode(corrupt)))
        assertEquals(corrupt, GenerationStore.decodeOrCorrupt(byteArrayOf(1, 2)))
        request("preview", "v1", "corrupt")
        request("macro", "v1")
        repeat(2) { tasks.removeFirst().run() }
        assertEquals("corrupt", GenerationStore.decode(request("preview", "v1")!!.bytes!!).state)
        assertEquals("ready", request("macro", "v1")!!.state)
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun workerFailurePublishesTerminalResultAndNotifiesEvenIfNotificationThrows() {
        val worker = BindingCache(Executor { tasks.add(it) }) {
            notifications++
            throw SecurityException()
        }
        worker.request("camera", "v1", emptyList()) { throw IOException("書き込み失敗") }
        tasks.removeFirst().run()
        assertEquals(1, notifications)
        assertFalse(worker.status().first)
        val result = worker.request("camera", "v1", emptyList()) { error("再実行") }
        assertEquals("failed", result?.state)
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun resetDiscardsQueuedWorkAndRejectsOldExternalClaims() {
        val directory = Files.createTempDirectory("camera-feature").toFile()
        try {
            val store = GenerationStore(directory)
            val token = store.beginExternal("feature").token!!
            cache.request("camera", "v1", emptyList()) { error("旧世代を再実行") }
            cache.reset(store::clear)
            assertNull(cache.feature { store.beginExternal("feature") })
            assertNull(request("camera", "v1"))
            tasks.removeFirst().run()
            assertEquals(0, notifications)
            tasks.removeFirst().run()
            assertTrue(cache.status().first)
            assertEquals(false, cache.feature {
                store.finishExternal("feature", token, GenerationStore.Result("ready"))
            })
            tasks.removeFirst().run()
            assertEquals("ready", request("camera", "v1")!!.state)
            assertEquals(2, notifications)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun runningScanCannotRepublishAfterResetWithIdenticalApk() {
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val order = mutableListOf<String>()
        val worker = BindingCache(executor) { order.add("notify") }
        try {
            worker.request("camera", "v1", emptyList()) {
                started.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
                order.add("old")
                GenerationStore.Result("failed")
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            worker.reset { order.add("clear") }
            worker.request("camera", "v1", emptyList()) {
                order.add("new")
                GenerationStore.Result("ready")
            }
            finish.countDown()
            executor.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(listOf("old", "clear", "notify", "new", "notify"), order)
            assertEquals("ready", worker.status().second.getValue("camera").state)
            assertFalse(worker.status().first)
        } finally {
            finish.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun markerAndFinalWriteErrorsDoNotEscapeTheStore() {
        val directory = Files.createTempDirectory("camera-io").toFile()
        try {
            val store = GenerationStore(directory)
            val tmp = File(directory, GenerationStore.digest("v1") + ".bin.tmp")
            assertTrue(tmp.mkdir())
            assertEquals("failed", store.readOrExplore("v1") { error("探索開始前の失敗") }.state)
            tmp.delete()
            var explored = false
            val result = store.readOrExplore("v1") {
                explored = true
                check(tmp.mkdir())
                emptyMap()
            }
            assertTrue(explored)
            assertEquals("failed", result.state)
            assertFalse(tmp.exists())
            assertEquals("ready", store.readOrExplore("v1") { emptyMap() }.state)
        } finally {
            directory.deleteRecursively()
        }
    }
}
