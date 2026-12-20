package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.HAL_SKIP_TELE_3X_BIT
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.SPECIAL_IMAGE_QUALITY_POLICY_KEY
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.applySpecialImageQualityPolicy
import net.ryuya_dev.galaxycamera.Tele3xSkipPolicy.rewriteSessionKeys
import org.junit.Assert.*
import org.junit.Test

class Tele3xSkipPolicyTest {
    @Test
    fun bitAndVendorKeyMatchHalContract() {
        assertEquals("samsung.android.control.specialImageQualityPolicy", SPECIAL_IMAGE_QUALITY_POLICY_KEY)
        assertEquals(0x01000000L, HAL_SKIP_TELE_3X_BIT)
        assertEquals(0x01000000L, applySpecialImageQualityPolicy(null, true))
        assertEquals(0L, applySpecialImageQualityPolicy(null, false))
    }

    @Test
    fun repeatedWritesChangeOnlyBit24IncludingSignedValues() {
        for (value in (0L..7L) + listOf(-1L, Long.MIN_VALUE, Long.MAX_VALUE, 0x1234567887654321L)) {
            val enabled = applySpecialImageQualityPolicy(value, true)
            val disabled = applySpecialImageQualityPolicy(value, false)
            assertEquals(0x01000000L, enabled xor disabled)
            assertEquals(0x01000000L, enabled and 0x01000000L)
            assertEquals(value and 0x01000000L.inv(), disabled)
            for (previous in listOf(enabled, disabled)) {
                assertEquals(enabled, applySpecialImageQualityPolicy(previous, true))
                assertEquals(disabled, applySpecialImageQualityPolicy(previous, false))
            }
        }
    }

    private class Key(val name: String)
    private val fallback = Key(SPECIAL_IMAGE_QUALITY_POLICY_KEY)
    private fun rewrite(keys: Map<*, *>, enabled: Boolean) = rewriteSessionKeys(keys, enabled, fallback) {
        it is Key && it.name == SPECIAL_IMAGE_QUALITY_POLICY_KEY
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
