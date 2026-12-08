package net.ryuya_dev.galaxycamera.compat

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

/**
 * [CameraDexResolvers] のインメモリキャッシュ・メインスレッド同期スキャン回避と
 * [DexKitProvider.buildIdentityKey] の区切り文字を検証するテスト。
 */
class CameraDexResolversTest {
    @Test
    fun mainThreadMissSchedulesBackgroundScanWithoutBlockingAndCachesResult() {
        val queued = CopyOnWriteArrayList<Runnable>()
        val manualWorker = Executor { queued += it }
        val onMain = AtomicBoolean(true)
        val peekCalls = AtomicInteger()
        val scanCalls = AtomicInteger()
        val resolver =
            CameraDexResolvers.OffMainResolver<CameraDexResolvers.PreviewCallbackBindings>(
                worker = manualWorker,
                isMainThread = onMain::get,
            )

        // 初回メインスレッドのキャッシュミスでは同期スキャンせず null を返し、ワーカーへ 1 回だけ投入する
        val first =
            resolver.resolve(
                key = "/app/camera.apk|preview",
                peekCached = {
                    peekCalls.incrementAndGet()
                    null
                },
                scanAndStore = {
                    scanCalls.incrementAndGet()
                    CameraDexResolvers.PreviewCallbackBindings("com.example.PhotoMakerBase$7")
                },
            )
        assertNull(first)
        assertEquals(1, peekCalls.get())
        assertEquals(0, scanCalls.get())
        assertEquals(1, queued.size)

        // ワーカー完了前の連続呼び出し（CameraHooks17 → FlashFocus17）でも重複スキャン投入しない
        val second =
            resolver.resolve(
                key = "/app/camera.apk|preview",
                peekCached = {
                    peekCalls.incrementAndGet()
                    null
                },
                scanAndStore = {
                    scanCalls.incrementAndGet()
                    CameraDexResolvers.PreviewCallbackBindings("com.example.PhotoMakerBase$7")
                },
            )
        assertNull(second)
        assertEquals(0, scanCalls.get())
        assertEquals(1, queued.size)

        // バックグラウンドワーカー実行後はインメモリキャッシュから即座に返却され、Binder (peek) は呼ばれない
        queued.removeAt(0).run()
        assertEquals(1, scanCalls.get())

        val peekBeforeHit = peekCalls.get()
        val hit =
            resolver.resolve(
                key = "/app/camera.apk|preview",
                peekCached = {
                    peekCalls.incrementAndGet()
                    null
                },
                scanAndStore = { error("インメモリヒット時は再スキャン不可") },
            )
        assertEquals("com.example.PhotoMakerBase$7", hit?.callbackClass)
        assertEquals(peekBeforeHit, peekCalls.get())
    }

    @Test
    fun cacheHitReturnsSynchronouslyOnMainThreadAndAvoidsDuplicateBinderCalls() {
        val peekCalls = AtomicInteger()
        val resolver =
            CameraDexResolvers.OffMainResolver<CameraDexResolvers.PreviewCallbackBindings>(
                worker = Executor { error("キャッシュヒット時にワーカーを起動してはいけない") },
                isMainThread = { true },
            )
        val expected = CameraDexResolvers.PreviewCallbackBindings("com.example.PhotoMakerBase$6")

        val first =
            resolver.resolve(
                key = "/app/camera.apk|preview",
                peekCached = {
                    peekCalls.incrementAndGet()
                    expected
                },
                scanAndStore = { error("キャッシュヒット時にスキャン不可") },
            )
        val second =
            resolver.resolve(
                key = "/app/camera.apk|preview",
                peekCached = {
                    peekCalls.incrementAndGet()
                    expected
                },
                scanAndStore = { error("キャッシュヒット時にスキャン不可") },
            )

        assertEquals(expected, first)
        assertEquals(expected, second)
        // 2 回目はインメモリキャッシュで解決されるため peek は 1 回のみ
        assertEquals(1, peekCalls.get())
    }

    @Test
    fun identityKeyIncludesPipeDelimiterBetweenLastUpdateTimeAndApkPaths() {
        val key =
            DexKitProvider.buildIdentityKey(
                schema = 3,
                moduleVersion = 41L,
                profileHash = "hash456",
                sdkInt = 37,
                fingerprint = "fp/camera",
                packageName = "com.sec.android.app.camera",
                hostVersionCode = 1700043000L,
                lastUpdateTime = 1700000001234L,
                apkEntries = listOf("/system/camera.apk:500:900"),
            )
        assertTrue(key.contains("|1700000001234|/system/camera.apk:500:900"))
        assertEquals(9, key.split("|").size)
    }
}
