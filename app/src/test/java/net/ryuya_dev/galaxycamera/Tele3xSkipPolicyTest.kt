package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.HAL_MACRO_MODE_BIT
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.HAL_SKIP_TELE_3X_BIT
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.INITIAL_ZOOM_RATIO_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.MACRO_INITIAL_ZOOM_RATIO
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.RANGE_SENSOR_MODE_ENABLED
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.RANGE_SENSOR_MODE_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.SPECIAL_IMAGE_QUALITY_POLICY_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.applySpecialImageQualityPolicy
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.rewriteSessionKeys
import org.junit.Assert.*
import org.junit.Test

class Tele3xSkipPolicyTest {
    @Test
    fun bitAndVendorKeyMatchHalContract() {
        assertEquals("samsung.android.control.specialImageQualityPolicy", SPECIAL_IMAGE_QUALITY_POLICY_KEY)
        assertEquals("samsung.android.control.rangeSensorMode", RANGE_SENSOR_MODE_KEY)
        assertEquals(0, RANGE_SENSOR_MODE_ENABLED)
        assertEquals("samsung.android.control.initialZoomRatio", INITIAL_ZOOM_RATIO_KEY)
        assertEquals(0.6f, MACRO_INITIAL_ZOOM_RATIO, 0f)
        assertEquals(0x01000000L, HAL_SKIP_TELE_3X_BIT)
        assertEquals(0x02000000L, HAL_MACRO_MODE_BIT)
        assertEquals(0x02000000L, applySpecialImageQualityPolicy(null, true, true))
        assertEquals(0x02000000L, applySpecialImageQualityPolicy(null, false, true))
        assertEquals(0x01000000L, applySpecialImageQualityPolicy(null, true))
        assertEquals(0L, applySpecialImageQualityPolicy(null, false))
    }

    @Test
    fun repeatedWritesChangeOnlyTheTwoCompanionBitsIncludingSignedValues() {
        for (value in (0L..7L) + listOf(-1L, Long.MIN_VALUE, Long.MAX_VALUE, 0x1234567887654321L)) {
            val enabled = applySpecialImageQualityPolicy(value, true)
            val disabled = applySpecialImageQualityPolicy(value, false)
            assertEquals(0x01000000L, enabled xor disabled)
            assertEquals(0x01000000L, enabled and 0x01000000L)
            assertEquals(value and 0x03000000L.inv(), disabled)
            val macro = disabled or 0x02000000L
            for (previous in listOf(enabled, disabled, macro, macro or enabled)) {
                assertEquals(macro, applySpecialImageQualityPolicy(previous, true, true))
                assertEquals(macro, applySpecialImageQualityPolicy(previous, false, true))
                assertEquals(enabled, applySpecialImageQualityPolicy(previous, true))
                assertEquals(disabled, applySpecialImageQualityPolicy(previous, false))
            }
        }
    }

    private class Key(val name: String)
    private val fallback = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY)
    private val rangeSensor = Key(RANGE_SENSOR_MODE_KEY)
    private val initialZoom = Key(INITIAL_ZOOM_RATIO_KEY)
    private fun rewrite(keys: Map<*, *>, enabled: Boolean) = rewriteSessionKeys(keys, enabled, fallback) {
        it is Key && it.name == SPECIAL_IMAGE_QUALITY_POLICY_KEY
    }

    private fun rewriteWithSensor(
        keys: Map<*, *>,
        macroMode: Boolean,
        skipTele3x: Boolean = false,
        initialZoomRatioKey: Key? = null,
    ) =
        rewriteSessionKeys(
            keys, skipTele3x, fallback, macroMode,
            rangeSensorKey = rangeSensor,
            initialZoomRatioKey = initialZoomRatioKey,
            matchesRangeSensor = { it is Key && it.name == RANGE_SENSOR_MODE_KEY },
            matchesInitialZoomRatio = { it is Key && it.name == INITIAL_ZOOM_RATIO_KEY },
            matches = { it is Key && it.name == SPECIAL_IMAGE_QUALITY_POLICY_KEY },
        )

    @Test
    fun existingPositionalMatcherDefaultsToSkipOnly() {
        val matches: (Any?) -> Boolean = { it === fallback }
        val result = rewriteSessionKeys(mapOf(fallback to HAL_MACRO_MODE_BIT), true, fallback, matches)
        assertEquals(HAL_SKIP_TELE_3X_BIT, result[fallback])
    }

    @Test
    fun existingPositionalSensorAndPolicyMatchersLeaveInitialZoomAlone() {
        val originalSensor = Key(RANGE_SENSOR_MODE_KEY)
        val input = mapOf<Any, Any>(originalSensor to 2, initialZoom to 1.0f)
        val result = rewriteSessionKeys(
            input, false, fallback, true, rangeSensor, { it === originalSensor }, { it === fallback },
        )
        assertEquals(mapOf(originalSensor to 0, initialZoom to 1.0f, fallback to HAL_MACRO_MODE_BIT), result)
    }

    @Test
    fun macroReusesInitialZoomKeyAndChangesOnlyTheCopyWhenOtherSettingsAreReady() {
        val originalZoom = Key(INITIAL_ZOOM_RATIO_KEY)
        val input = mapOf<Any, Any>(fallback to HAL_MACRO_MODE_BIT, rangeSensor to 0, originalZoom to 1.0f)
        val macro = rewriteWithSensor(input, macroMode = true, initialZoomRatioKey = initialZoom)
        assertNotSame(input, macro)
        assertEquals(input.keys.toList(), macro.keys.toList())
        assertSame(originalZoom, macro.keys.last())
        assertEquals(0.6f, macro[originalZoom])
        assertEquals(1.0f, input[originalZoom])
        assertEquals(input, rewriteWithSensor(input, macroMode = true))
    }

    @Test
    fun macroAddsMissingInitialZoomEvenWhenPolicyAndSensorAreAlreadySet() {
        val input = mapOf<Any, Any>(fallback to HAL_MACRO_MODE_BIT, rangeSensor to 0, INITIAL_ZOOM_RATIO_KEY to 1.0f)
        val macro = rewriteWithSensor(input, macroMode = true, initialZoomRatioKey = initialZoom)
        assertEquals(input.keys.toList() + initialZoom, macro.keys.toList())
        assertEquals(0.6f, macro[initialZoom])
        assertEquals(1.0f, macro[INITIAL_ZOOM_RATIO_KEY])
        assertFalse(input.containsKey(initialZoom))
    }

    @Test
    fun normalModeNeitherChangesNorAddsInitialZoom() {
        val originalZoom = Key(INITIAL_ZOOM_RATIO_KEY)
        for (skip in listOf(false, true)) {
            val input = mapOf<Any, Any>(fallback to HAL_MACRO_MODE_BIT, originalZoom to 1.0f)
            val normal = rewriteWithSensor(input, macroMode = false, skipTele3x = skip, initialZoomRatioKey = initialZoom)
            assertEquals(input.keys.toList(), normal.keys.toList())
            assertEquals(1.0f, normal[originalZoom])
            val missing = rewriteWithSensor(
                input - originalZoom, macroMode = false, skipTele3x = skip, initialZoomRatioKey = initialZoom,
            )
            assertFalse(missing.containsKey(initialZoom))
        }
    }

    @Test
    fun onlyMacroAddsMissingRangeSensorEvenWhenPolicyIsAlreadySet() {
        val input = mapOf<Any, Any>(fallback to HAL_MACRO_MODE_BIT, RANGE_SENSOR_MODE_KEY to 2)
        val macro = rewriteWithSensor(input, macroMode = true)
        assertNotSame(input, macro)
        assertEquals(listOf(fallback, RANGE_SENSOR_MODE_KEY, rangeSensor), macro.keys.toList())
        assertEquals(HAL_MACRO_MODE_BIT, macro[fallback])
        assertEquals(0, macro[rangeSensor])
        assertEquals(2, macro[RANGE_SENSOR_MODE_KEY])
        assertFalse(input.containsKey(rangeSensor))
        assertFalse(rewriteWithSensor(input, macroMode = false).containsKey(rangeSensor))
    }

    @Test
    fun macroReusesRangeSensorKeyAndLeavesTheOriginalSessionUntouched() {
        val original = Key(RANGE_SENSOR_MODE_KEY)
        for (value in listOf(null, 0, 1, 2)) {
            val input = mapOf(original to value, fallback to HAL_MACRO_MODE_BIT)
            val macro = rewriteWithSensor(input, macroMode = true, skipTele3x = true)
            assertNotSame(input, macro)
            assertEquals(input.keys.toList(), macro.keys.toList())
            assertSame(original, macro.keys.first())
            assertEquals(0, macro[original])
            assertEquals(HAL_MACRO_MODE_BIT, macro[fallback])
            assertEquals(value, input[original])
            for (skip in listOf(false, true)) {
                val normal = rewriteWithSensor(input, macroMode = false, skipTele3x = skip)
                assertEquals(input.keys.toList(), normal.keys.toList())
                assertEquals(value, normal[original])
                assertEquals(if (skip) HAL_SKIP_TELE_3X_BIT else 0L, normal[fallback])
            }
            val withoutSensor = rewriteSessionKeys(input, false, fallback, true, { it === fallback })
            assertEquals(input, withoutSensor)
        }
    }

    @Test
    fun macroTakesPriorityWithoutMutatingTheSessionOrOtherBits() {
        val original = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY)
        val keys = mapOf(original to 0x81000005L)
        val macro = rewriteSessionKeys(keys, true, fallback, macroMode = true) { it === original }
        assertEquals(mapOf(original to 0x82000005L), macro)
        assertEquals(0x81000005L, keys[original])
        assertEquals(keys, rewrite(macro, true))
        assertEquals(0x80000005L, rewrite(macro, false)[original])
        val added = rewriteSessionKeys(emptyMap<Any, Any>(), false, fallback, true) { false }
        assertEquals(HAL_MACRO_MODE_BIT, added[fallback])
    }

    @Test
    fun copiesInOrderAndKeepsExistingKeyAndOriginalMap() {
        val original = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY)
        val value = Any()
        val input = mapOf(null to value, original to 5L, "other" to null)
        val enabled = rewrite(input, true)
        assertNotSame(input, enabled)
        assertEquals(input.keys.toList(), enabled.keys.toList())
        assertSame(original, enabled.keys.elementAt(1))
        assertSame(value, enabled[null])
        assertEquals(5L, input[original])
        assertEquals(0x01000005L, enabled[original])
        assertEquals(input, rewrite(enabled, false))
    }

    @Test
    fun missingOrNonLongPolicyStartsAtZeroAndStringKeyIsUnrelated() {
        val input = mapOf(SPECIAL_IMAGE_QUALITY_POLICY_KEY to 7L)
        val result = rewrite(input, true)
        assertEquals(listOf(SPECIAL_IMAGE_QUALITY_POLICY_KEY, fallback), result.keys.toList())
        assertEquals(7L, result[SPECIAL_IMAGE_QUALITY_POLICY_KEY])
        assertEquals(HAL_SKIP_TELE_3X_BIT, result[fallback])
        assertEquals(0L, rewrite(emptyMap<Any, Any>(), false)[fallback])
        for (value in listOf(null, 7, "7")) {
            assertEquals(HAL_SKIP_TELE_3X_BIT, rewrite(mapOf(fallback to value), true)[fallback])
        }
    }
}
