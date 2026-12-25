package net.ryuya_dev.galaxycamera

import android.content.SharedPreferences
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

/** [CrashGuard] のリセット時バージョン保持・OS更新自動解除・非同期 arm 永続化を検証するテスト。 */
class CrashGuardTest {
    @Test
    fun recorderAndMainProcessDoNotOverwriteEachOthersCrashHistory() {
        val main = CrashGuard.preferencesName(ConfigProvider.SMART_CAPTURE)
        assertEquals("galaxycamera.guard", main)
        assertEquals(main, CrashGuard.preferencesName(ConfigProvider.CAMERA))
        assertNotEquals(main, CrashGuard.preferencesName("${ConfigProvider.SMART_CAPTURE}:screenrecorder"))
    }

    /** 純粋 JVM テスト用のインメモリ SharedPreferences 実装。 */
    private class MemoryPrefs : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        val commitCount = AtomicInteger()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (data[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (data[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (data[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private var cleared = false
            private val updates = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = values
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) updates[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals += key
            }

            override fun clear(): SharedPreferences.Editor = apply {
                cleared = true
            }

            override fun commit(): Boolean {
                synchronized(data) {
                    if (cleared) data.clear()
                    removals.forEach { data.remove(it) }
                    for ((k, v) in updates) {
                        if (v == null) data.remove(k) else data[k] = v
                    }
                }
                commitCount.incrementAndGet()
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }

    @Test
    fun resetPreservesVersionsAndFingerprintSoNextFirstCrashIsCounted() {
        val prefs = MemoryPrefs()
        val direct = Executor { it.run() }
        val now = AtomicLong(10_000L)

        fun createGuard(
            pid: Int,
            exits: List<CrashGuard.ExitRecord> = emptyList(),
            fingerprint: String = "fp-1",
            moduleVersion: Int = 41,
            hostVersion: Long = 1700043000L,
        ) =
            CrashGuard(
                prefs = prefs,
                persistenceExecutor = direct,
                moduleVersion = moduleVersion,
                hostVersion = hostVersion,
                fingerprint = fingerprint,
                pidProvider = { pid },
                nowProvider = now::get,
                exitReasonsProvider = { exits },
            )

        // 3 回クラッシュさせてブロック状態にする
        var guard = createGuard(pid = 100)
        guard.arm()
        now.addAndGet(1_000L)
        guard = createGuard(pid = 101, exits = listOf(CrashGuard.ExitRecord(CrashWindow.REASON_CRASH, 100, "crash1", 10_500L)))
        assertTrue(guard.allowed())
        guard.arm()
        now.addAndGet(1_000L)
        guard = createGuard(pid = 102, exits = listOf(CrashGuard.ExitRecord(CrashWindow.REASON_CRASH, 100, "crash2", 11_500L)))
        assertTrue(guard.allowed())
        guard.arm()
        now.addAndGet(1_000L)
        guard = createGuard(pid = 103, exits = listOf(CrashGuard.ExitRecord(CrashWindow.REASON_CRASH, 100, "crash3", 12_500L)))
        assertFalse(guard.allowed())

        // 手動リセットで解除し、バージョン・フィンガープリントが消えていないことを検証する
        guard.reset("manual-reset-1")
        assertTrue(guard.allowed())
        assertEquals(41, prefs.getInt("moduleVersion", 0))
        assertEquals(1700043000L, prefs.getLong("hostVersion", 0L))
        assertEquals("fp-1", prefs.getString("fingerprint", ""))

        // リセット直後の初回クラッシュが versionChanged で消されずに 1 件目として計上されること
        guard.arm()
        now.addAndGet(1_000L)
        val afterFirstCrash =
            createGuard(
                pid = 104,
                exits = listOf(CrashGuard.ExitRecord(CrashWindow.REASON_CRASH, 100, "after-reset-1", 13_500L)),
            )
        assertTrue(afterFirstCrash.allowed())
        assertEquals(1, prefs.getInt("count", 0))
    }

    @Test
    fun fingerprintChangeAutomaticallyClearsBlockedState() {
        val prefs = MemoryPrefs()
        val direct = Executor { it.run() }

        // 事前にブロック状態を永続化しておく
        prefs
            .edit()
            .putInt("moduleVersion", 41)
            .putLong("hostVersion", 1700043000L)
            .putString("fingerprint", "fp-old")
            .putBoolean("blocked", true)
            .putInt("count", 3)
            .commit()

        val sameFp =
            CrashGuard(
                prefs = prefs,
                persistenceExecutor = direct,
                moduleVersion = 41,
                hostVersion = 1700043000L,
                fingerprint = "fp-old",
                pidProvider = { 200 },
                nowProvider = { 50_000L },
                exitReasonsProvider = { emptyList() },
            )
        assertFalse(sameFp.allowed())

        // OS アップデート（Build.FINGERPRINT 変化）で自動解除されること
        val updatedFp =
            CrashGuard(
                prefs = prefs,
                persistenceExecutor = direct,
                moduleVersion = 41,
                hostVersion = 1700043000L,
                fingerprint = "fp-new",
                pidProvider = { 201 },
                nowProvider = { 60_000L },
                exitReasonsProvider = { emptyList() },
            )
        assertTrue(updatedFp.allowed())
        assertEquals(0, prefs.getInt("count", 0))
        assertEquals("fp-new", prefs.getString("fingerprint", ""))
    }

    @Test
    fun armOffloadsCommitToBackgroundExecutorAndRespectsDebounceAndResetEpoch() {
        val prefs = MemoryPrefs()
        val queued = CopyOnWriteArrayList<Runnable>()
        val manualExecutor = Executor { queued += it }
        val now = AtomicLong(100_000L)

        val guard =
            CrashGuard(
                prefs = prefs,
                persistenceExecutor = manualExecutor,
                moduleVersion = 41,
                hostVersion = 1700043000L,
                fingerprint = "fp-1",
                pidProvider = { 300 },
                nowProvider = now::get,
                exitReasonsProvider = { emptyList() },
            )
        val commitsAfterInit = prefs.commitCount.get()

        // arm() は呼び出しスレッドで commit() せず、バックグラウンドへ投入する
        guard.arm()
        assertEquals(commitsAfterInit, prefs.commitCount.get())
        assertEquals(1, queued.size)

        // 30 秒以内の再呼び出しはデバウンスされる
        now.addAndGet(5_000L)
        guard.arm()
        assertEquals(1, queued.size)

        // バックグラウンドタスク実行前に reset() された場合、古い arm タスクは書き込まないこと
        guard.reset("token-after-arm")
        queued.removeAt(0).run()
        assertEquals(-1, prefs.getInt("pid", -1))

        // reset() 後の新規 arm() はバックグラウンド実行で正常に永続化されること
        now.addAndGet(1_000L)
        guard.arm()
        assertEquals(1, queued.size)
        queued.removeAt(0).run()
        assertEquals(300, prefs.getInt("pid", -1))
        assertEquals(106_000L, prefs.getLong("operation", 0L))
    }

    @Test
    fun delayedRestartCountsExitTimeAndIgnoresExitsOutsideOperationWindow() {
        for (elapsed in listOf(-1L, 0L, 119_999L, 120_000L)) {
            val prefs = MemoryPrefs()
            val operation = 100_000L
            val exit = operation + elapsed
            fun guard(pid: Int, now: Long) = CrashGuard(
                prefs, Executor { it.run() }, 58, 1L, "fp", { pid }, { now },
                { listOf(CrashGuard.ExitRecord(CrashWindow.REASON_CRASH, 100, null, exit)) },
            )
            guard(1, operation).arm()
            guard(2, operation + 900_000L)
            val counted = elapsed in 0L until 120_000L
            assertEquals(if (counted) 1 else 0, prefs.getInt("count", 0))
            assertEquals(if (counted) exit else 0L, prefs.getLong("window", 0L))
            guard(3, operation + 950_000L)
            assertEquals(if (counted) 1 else 0, prefs.getInt("count", 0))
        }
    }

    @Test
    fun retiredGuardCannotOverwriteTheNextGeneration() {
        val prefs = MemoryPrefs()
        val tasks = ArrayDeque<Runnable>()
        val guard = CrashGuard(prefs, Executor { tasks.add(it) }, 58, 1L, "fp", { 10 }, { 100L }, { emptyList() })
        guard.arm()
        guard.retire()
        prefs.edit().putInt("pid", 11).commit()
        tasks.removeFirst().run()
        guard.arm()
        assertTrue(tasks.isEmpty())
        assertEquals(11, prefs.getInt("pid", 0))
    }
}
