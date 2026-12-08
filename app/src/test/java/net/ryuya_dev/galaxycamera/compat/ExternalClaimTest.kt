package net.ryuya_dev.galaxycamera.compat

import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

/** 外部ホスト向けクレーム制御の排他性・リトライ回復・解放を検証するテスト。 */
class ExternalClaimTest {
    private fun temporary(test: (File) -> Unit) {
        val directory = Files.createTempDirectory("module-owned-discovery").toFile()
        try {
            test(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun onlyClaimantCanFinishAndCompletedResultCannotBeOverwritten() = temporary { directory ->
        val store = GenerationStore(directory)
        val token = store.beginExternal("v1").token!!
        val result =
            GenerationStore.Result("ready", mapOf("found" to "live.Type", "missing" to null))
        assertFalse(store.finishExternal("v1", "wrong", result))
        assertTrue(store.finishExternal("v1", token, result))
        assertFalse(store.finishExternal("v1", token, GenerationStore.Result("failed")))
        assertNull(store.beginExternal("v1").token)
        assertEquals(result, store.beginExternal("v1").result)
        assertEquals(result, store.readOrExplore("v1") { error("must not explore") })
    }

    @Test
    fun expiredClaimRetriesUpToMaxAttemptsThenStops() = temporary { directory ->
        val now = AtomicLong(1_000L)
        fun openStore() = GenerationStore(directory, claimTimeoutMs = 60_000L, clock = now::get)

        assertNotNull(openStore().beginExternal("v1").token)
        val duringLease = openStore().beginExternal("v1")
        assertNull(duringLease.token)
        assertEquals("interrupted", duringLease.result.state)

        now.addAndGet(61_000L)
        assertNotNull(openStore().beginExternal("v1").token)
        now.addAndGet(61_000L)
        assertNotNull(openStore().beginExternal("v1").token)

        now.addAndGet(61_000L)
        val exhausted = openStore().beginExternal("v1")
        assertNull(exhausted.token)
        assertEquals("interrupted", exhausted.result.state)
        assertNotNull(openStore().beginExternal("v2").token)
    }

    @Test
    fun concurrentHostsHaveOneClaimEvenWhenCreatingTheDirectoryTogether() = temporary { parent ->
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(50) { iteration ->
                val directory = File(parent, "first-start-$iteration")
                val results =
                    pool
                        .invokeAll(
                            (1..16).map {
                                Callable {
                                    GenerationStore(directory).beginExternal("same-version")
                                }
                            }
                        )
                        .map { it.get() }
                assertEquals(1, results.count { it.token != null })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun nativeUnavailableAndReleaseRemainRecoverableWhileCorruptionIsTerminal() = temporary { directory ->
        val store = GenerationStore(directory)
        val token1 = store.beginExternal("native").token!!
        assertTrue(
            store.finishExternal("native", token1, GenerationStore.Result("native-unavailable"))
        )
        val token2 = store.beginExternal("native").token
        assertNotNull(token2)

        assertTrue(store.releaseExternal("native", token2!!))
        val token3 = store.beginExternal("native").token
        assertNotNull(token3)
        assertTrue(store.finishExternal("native", token3!!, GenerationStore.Result("ready", mapOf("k" to "v"))))
        assertNull(store.beginExternal("native").token)

        val broken = store.beginExternal("broken").token!!
        File(directory, GenerationStore.digest("broken") + ".bin").writeText("invalid")
        assertEquals("corrupt", store.beginExternal("broken").result.state)
        assertFalse(store.finishExternal("broken", broken, GenerationStore.Result("ready")))
    }
}
