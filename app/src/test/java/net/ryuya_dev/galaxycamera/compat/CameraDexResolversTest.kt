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
    fun macroFallbackIsRestrictedToReviewedVersionsAndNeverMixesPartialBindings() {
        assertEquals("camera-macro-mode-v3", DexKitConfig.MACRO_MODE_RULE)
        assertTrue(DexKitConfig.MACRO_MODE_RULE in DexKitConfig.FEATURE_PREFIXES)
        val known = checkNotNull(CameraDexResolvers.macroBindings(null, reviewed = true))
        assertEquals("l9.j0", known["commandIdClass"])
        assertEquals("sd.l", known["photoZoomControllerClass"])
        assertEquals("m", known["setZoomPropertyMethod"])
        assertEquals("cd.a", known["shootingModeZoomControllerClass"])
        assertEquals("j", known["applyZoomPropertyMethod"])
        assertEquals("a", known["zoomListAddMethod"])
        assertEquals("gd.i", known["photoFeatureClass"])
        assertEquals("Z", known["setShootingModeMethod"])
        assertEquals("l9.f0", known["cameraSettingsKeyClass"])
        assertEquals("a0", known["setCameraSettingValueMethod"])
        assertNull(CameraDexResolvers.macroBindings(null, reviewed = false))
        val changed = known + mapOf(
            "commandIdClass" to "example.Command",
            "shootingModeZoomControllerClass" to "example.ZoomController",
            "applyZoomPropertyMethod" to "applyZoom",
            "zoomListAddMethod" to "addZoom",
            "cameraSettingsKeyClass" to "example.SettingsKey",
            "setCameraSettingValueMethod" to "setValue",
        )
        assertEquals(changed, CameraDexResolvers.macroBindings(changed, reviewed = false))
        assertEquals(changed, CameraDexResolvers.macroBindings(changed, reviewed = true))
        for (key in known.keys) {
            val partial = changed - key
            assertNull(CameraDexResolvers.macroBindings(partial, reviewed = false))
            assertEquals(known, CameraDexResolvers.macroBindings(partial, reviewed = true))
        }
    }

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

    @Test
    fun retirementCancelsQueuedScansAndRejectsLateRequests() {
        val tasks = ArrayDeque<Runnable>()
        val resolver = CameraDexResolvers.OffMainResolver<String>(Executor { tasks.add(it) }) { true }
        assertTrue(resolver.canRetire())
        assertNull(resolver.resolve("camera", { null }) { error("退役後の探索") })
        assertFalse(resolver.canRetire())
        assertNull(resolver.resolve("camera", { error("探索中の重複照会") }) { error("重複実行") })
        resolver.retire()
        tasks.single().run()
        assertNull(resolver.resolve("camera", { error("退役後の照会") }) { error("退役後の実行") })
        assertTrue(resolver.canRetire())
    }

    @Test
    fun corruptFeatureIsTerminalWhileIndependentScanCompletes() {
        val resolver = CameraDexResolvers.OffMainResolver<GenerationStore.Result>(Executor { it.run() }) { false }
        val corrupt = GenerationStore.decodeOrCorrupt(byteArrayOf(0))
        assertEquals(corrupt, resolver.resolve("preview", { corrupt }) { error("再探索") })
        assertEquals(corrupt, resolver.resolve("preview", { error("再照会") }) { error("再探索") })
        val ready = GenerationStore.Result("ready", mapOf("macro" to "found"))
        assertEquals(ready, resolver.resolve("macro", { null }) { ready })
        assertTrue(resolver.canRetire())
    }
}
