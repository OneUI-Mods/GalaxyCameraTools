package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.Tele3xOverrides.WriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Tele3xOverridesTest {
    private val overrides = Tele3xOverrides()
    private val maker = Any()
    private val writes = mutableListOf<Boolean?>()

    private fun write(value: Boolean?): WriteResult {
        writes += value
        return WriteResult.ALL
    }

    @Test
    fun restoresFalseAndUnsetOncePerMaker() {
        val other = Any()
        assertTrue(overrides.update(maker, null, true, ::write))
        assertTrue(overrides.update(other, false, true, ::write))
        assertFalse(overrides.update(maker, true, true, ::write))
        assertTrue(overrides.update(maker, true, false, ::write))
        assertFalse(overrides.update(maker, null, false, ::write))
        assertTrue(overrides.update(other, true, false, ::write))
        assertEquals(listOf(true, true, null, false), writes)
    }

    @Test
    fun neverReleasesANativeLockEvenWhenRecordingStartsDuringOverride() {
        assertFalse(overrides.update(maker, true, true, ::write))
        assertFalse(overrides.update(maker, true, false, ::write))
        assertTrue(overrides.update(maker, false, true, ::write))
        overrides.onNativeSetting(maker, true)
        assertFalse(overrides.owns(maker))
        assertFalse(overrides.update(maker, true, false, ::write))
        assertEquals(listOf(true), writes)
    }

    @Test
    fun restoresLatestNativeSettingAfterReapplying() {
        assertTrue(overrides.update(maker, false, true, ::write))
        overrides.onNativeSetting(maker, null)
        assertFalse(overrides.update(maker, null, true, ::write))
        assertTrue(overrides.update(maker, true, false, ::write))
        assertEquals(listOf(true, true, null), writes)
    }

    @Test
    fun nativeChangeAtTheBoundaryReplacesTheSavedValueBeforeRestoring() {
        assertTrue(overrides.update(maker, null, true, ::write))
        overrides.onNativeSetting(maker, false)
        assertTrue(overrides.update(maker, null, false, ::write))
        assertEquals(listOf(true, false), writes)
        assertFalse(overrides.owns(maker))
    }

    @Test
    fun retriesPreviewOnlyAndFailedWritesWithoutLosingOriginal() {
        assertFalse(overrides.update(maker, false, true) { WriteResult.FAILED })
        assertFalse(overrides.owns(maker))
        assertTrue(overrides.update(maker, false, true) { WriteResult.PREVIEW_ONLY })
        assertFalse(overrides.update(maker, true, true, ::write))
        assertFalse(overrides.update(maker, true, true, ::write))
        assertFalse(overrides.update(maker, true, false) { WriteResult.FAILED })
        assertTrue(overrides.owns(maker))
        assertTrue(overrides.update(maker, true, false, ::write))
        assertEquals(listOf(true, false), writes)
    }
}
