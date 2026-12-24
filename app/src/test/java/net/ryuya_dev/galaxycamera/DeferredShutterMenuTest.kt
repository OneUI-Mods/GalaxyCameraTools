package net.ryuya_dev.galaxycamera

import dev.ryuya.xposedkit.CancelHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeferredShutterMenuTest {
    private lateinit var notifyReady: () -> Unit
    private var active = true
    private var cancellations = 0
    private var resolutions = 0
    private val installed = mutableListOf<String>()

    private fun schedule(
        readyNow: Boolean = false,
        resolve: () -> String? = { "menu" },
    ): CancelHandle =
        DeferredShutterMenu.schedule(
            register = { onReady ->
                notifyReady = onReady
                if (readyNow) {
                    onReady()
                    CancelHandle.NO_OP
                } else {
                    CancelHandle { cancellations++ }
                }
            },
            isActive = { active },
            resolve = {
                resolutions++
                resolve()
            },
            install = { installed.add(it) },
        )

    @Test
    fun activeGenerationInstallsAfterPreparation() {
        schedule()
        assertEquals(0, resolutions)
        assertTrue(installed.isEmpty())

        notifyReady()
        assertEquals(1, resolutions)
        assertEquals(listOf("menu"), installed)
    }

    @Test
    fun synchronousPreparationInstallsOnceDuringRegistration() {
        schedule(readyNow = true)
        assertEquals(listOf("menu"), installed)

        notifyReady()
        assertEquals(1, resolutions)
        assertEquals(listOf("menu"), installed)
    }

    @Test
    fun cancellationUnsubscribesAndIgnoresAlreadyPostedCallback() {
        val pending = schedule()
        pending.cancel()
        assertEquals(1, cancellations)

        notifyReady()
        assertEquals(0, resolutions)
        assertTrue(installed.isEmpty())
    }

    @Test
    fun retiredGenerationSkipsResolutionAndInstallation() {
        schedule()
        active = false
        notifyReady()
        assertEquals(0, resolutions)
        assertTrue(installed.isEmpty())
    }

    @Test
    fun missingBindingSkipsInstallation() {
        schedule { null }
        notifyReady()
        assertEquals(1, resolutions)
        assertTrue(installed.isEmpty())
    }

    @Test
    fun reentrantAndRepeatedNotificationsInstallOnlyOnce() {
        schedule {
            // 最初の解決が返る前に、もう一つの通知が先に登録を完了する。
            if (resolutions == 1) notifyReady()
            "menu"
        }
        notifyReady()
        notifyReady()
        assertEquals(2, resolutions)
        assertEquals(listOf("menu"), installed)
    }

    @Test
    fun cancellationDuringResolutionPreventsInstallation() {
        lateinit var pending: CancelHandle
        pending = schedule {
            pending.cancel()
            "menu"
        }
        notifyReady()
        assertEquals(1, cancellations)
        assertTrue(installed.isEmpty())
    }
}
