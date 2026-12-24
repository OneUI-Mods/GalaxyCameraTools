package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class QuickPanelLight17Test {
    private class Tile(@JvmField val mState: Any?)
    private class State(@JvmField var value: Boolean)
    private class IncompatibleState(@JvmField var value: String)

    private val tileClick = ThreadLocal<Boolean?>()
    private val requestedTileState = ThreadLocal<Boolean?>()

    private fun click(
        tile: Any?,
        relayEnabled: Boolean = true,
        cameraTorchEnabled: Boolean = true,
        onFailure: (Throwable) -> Unit = { throw it },
        proceed: () -> Any?,
    ): Any? =
        executeQuickPanelTileClick(
            tileClick = tileClick,
            requestedTileState = requestedTileState,
            relayEnabled = relayEnabled,
            cameraTorchEnabled = cameraTorchEnabled,
            tileInstance = tile,
            onFailure = onFailure,
            proceed = proceed,
        )

    private fun assertCleared() {
        assertNull(tileClick.get())
        assertNull(requestedTileState.get())
    }

    @Test
    fun relayMirrorsCurrentStateAndRequestsItsInverseOnlyDuringClick() {
        for (enabled in listOf(true, false)) {
            val state = State(!enabled)
            val result = click(Tile(state), cameraTorchEnabled = enabled) {
                assertEquals(true, tileClick.get())
                assertEquals(!enabled, requestedTileState.get())
                assertEquals(enabled, state.value)
                state
            }
            assertSame(state, result)
            assertCleared()
        }
    }

    @Test
    fun disabledRelayDoesNotReadTileState() {
        // フィールドのないオブジェクトを渡し、参照してしまった場合は失敗させる。
        val tile = Any()
        val result = click(tile, relayEnabled = false) {
            assertEquals(true, tileClick.get())
            assertNull(requestedTileState.get())
            tile
        }
        assertSame(tile, result)
        assertCleared()
    }

    private fun assertNativeFallback(tile: Any?) {
        val previousClick = tileClick.get()
        val previousRequest = requestedTileState.get()
        var failures = 0
        var calls = 0
        val result = click(tile, onFailure = {
            assertCleared()
            failures++
        }) {
            assertEquals(1, failures)
            assertCleared()
            calls++
            "native"
        }
        assertEquals("native", result)
        assertEquals(1, calls)
        assertEquals(previousClick, tileClick.get())
        assertEquals(previousRequest, requestedTileState.get())
    }

    @Test
    fun nullStateFallsBackWithoutLeakingClick() {
        assertNativeFallback(Tile(null))
    }

    @Test
    fun nullTileFallsBackWithoutLeakingClick() {
        assertNativeFallback(null)
    }

    @Test
    fun missingValueFieldFallsBackWithoutLeakingClick() {
        assertNativeFallback(Tile(Any()))
    }

    @Test
    fun failedBooleanWriteFallsBackWithoutPublishingRequest() {
        assertNativeFallback(Tile(IncompatibleState("off")))
    }

    @Test
    fun proceedExceptionPropagatesAfterCleanup() {
        val failure = IllegalStateException()
        val thrown = assertThrows(IllegalStateException::class.java) {
            click(Tile(State(false))) {
                assertEquals(true, tileClick.get())
                assertEquals(false, requestedTileState.get())
                throw failure
            }
        }
        assertSame(failure, thrown)
        assertCleared()
    }

    @Test
    fun nestedClickRestoresOuterRequest() {
        click(Tile(State(false)), cameraTorchEnabled = true) {
            assertEquals(false, requestedTileState.get())
            click(Tile(State(true)), cameraTorchEnabled = false) {
                assertEquals(true, tileClick.get())
                assertEquals(true, requestedTileState.get())
            }
            assertEquals(true, tileClick.get())
            assertEquals(false, requestedTileState.get())
            click(null, relayEnabled = false) {
                assertEquals(true, tileClick.get())
                assertNull(requestedTileState.get())
            }
            assertEquals(false, requestedTileState.get())
            assertNativeFallback(Tile(null))
            assertEquals(true, tileClick.get())
            assertEquals(false, requestedTileState.get())
        }
        assertCleared()
    }

    @Test
    fun failureHandlerExceptionRestoresOuterClick() {
        val failure = IllegalArgumentException()
        click(Tile(State(false))) {
            val thrown = assertThrows(IllegalArgumentException::class.java) {
                click(null, onFailure = {
                    assertCleared()
                    throw failure
                }) { error("例外後に標準処理が実行された") }
            }
            assertSame(failure, thrown)
            assertEquals(true, tileClick.get())
            assertEquals(false, requestedTileState.get())
        }
        assertCleared()
    }
}
