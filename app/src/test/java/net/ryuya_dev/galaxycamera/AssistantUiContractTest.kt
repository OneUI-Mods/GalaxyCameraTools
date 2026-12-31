package net.ryuya_dev.galaxycamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantUiContractTest {
    private val expectedKeys = listOf(
        listOf(ConfigProvider.FPS, ConfigProvider.LIGHT_PREVIEW, ConfigProvider.LENS_INDICATOR),
        listOf(ConfigProvider.LENS_MOTION, ConfigProvider.SKIP_TELE_3X, ConfigProvider.MACRO_MODE, ConfigProvider.ANIMATION),
        listOf(
            ConfigProvider.VIDEO, ConfigProvider.LIGHT, ConfigProvider.FOCUS,
            ConfigProvider.PANEL_LIGHT, ConfigProvider.CAMERA2,
        ),
    )

    @Test
    fun categoriesKeepTheirKeysTitlesOrderAndTrailingHint() {
        for (supported in listOf(true, false)) {
            val groups = AssistantUi17.visibleGroups(supported)
            assertEquals(
                listOf("galaxycamera.category.preview", "galaxycamera.category.lens", "galaxycamera.category.more"),
                groups.map { it.key },
            )
            assertEquals(listOf(10000, 10010, 10020), groups.map { it.order })
            assertEquals(
                listOf(
                    R.string.assistant_category_preview,
                    R.string.assistant_category_lens,
                    R.string.assistant_category_more,
                ),
                groups.map { it.titleRes },
            )
            assertEquals(listOf(false, false, true), groups.map { it.showApplyHint })
        }
    }

    @Test
    fun keylessCategoriesAlwaysContainAtLeastTwoItems() {
        // 純正の w1.a.c0() がキーのないカテゴリを単一スイッチとして扱うのを防ぐ。
        for (supported in listOf(true, false)) {
            for (group in AssistantUi17.visibleGroups(supported)) {
                val itemCount = group.switches.size + (if (group.showApplyHint) 1 else 0)
                assertTrue("${group.key}（望遠対応=$supported）の表示項目数は $itemCount 件", itemCount >= 2)
            }
        }
    }

    @Test
    fun companionSwitchesRequireTheirRespectiveLenses() {
        val supported = AssistantUi17.visibleGroups(true)
        assertEquals(expectedKeys, supported.map { group -> group.switches.map { it.key } })
        val teleOnly = AssistantUi17.visibleGroups(skipTele = true, macro = false)
        assertEquals(expectedKeys.flatten() - ConfigProvider.MACRO_MODE, teleOnly.flatMap { it.switches }.map { it.key })
        val unsupported = AssistantUi17.visibleGroups(false)
        assertEquals(
            supported.map { group ->
                group.copy(switches = group.switches.filterNot {
                    it.key in setOf(ConfigProvider.SKIP_TELE_3X, ConfigProvider.MACRO_MODE)
                })
            },
            unsupported,
        )
        assertEquals(
            expectedKeys.flatten() - ConfigProvider.SKIP_TELE_3X - ConfigProvider.MACRO_MODE,
            AssistantUi17.visibleSwitches(false).map { it.key },
        )
    }

    @Test
    fun switchesMatchAllDistinctWritableProviderKeysInOrder() {
        val switches = AssistantUi17.visibleSwitches(true)
        val keys = switches.map { it.key }
        assertEquals("macro_mode", ConfigProvider.MACRO_MODE)
        assertEquals("active_lens_indicator", ConfigProvider.LENS_INDICATOR)
        assertEquals(expectedKeys.flatten(), keys)
        assertEquals(keys.size, keys.distinct().size)
        val providerKeys = requireNotNull(ConfigProvider.KEYS)
        assertEquals(providerKeys.size, providerKeys.distinct().size)
        assertEquals(providerKeys.toSet() - ConfigProvider.SHUTTER_MENU, keys.toSet())
        assertFalse(ConfigProvider.SHUTTER_MENU in keys)
        assertEquals(
            listOf(
                R.string.photo_title, R.string.light_preview_title, R.string.lens_indicator_title,
                R.string.lens_motion_title, R.string.skip_tele_3x_title, R.string.macro_mode_title,
                R.string.raw_title,
                R.string.video_title, R.string.light_title, R.string.focus_title,
                R.string.panel_light_title, R.string.camera2_title,
            ),
            switches.map { it.titleRes },
        )
        assertEquals(
            listOf(
                R.string.assistant_photo_summary, R.string.assistant_light_preview_summary,
                R.string.assistant_lens_indicator_summary, R.string.assistant_lens_motion_summary,
                R.string.assistant_skip_tele_3x_summary, R.string.assistant_macro_mode_summary,
                R.string.assistant_raw_summary,
                R.string.assistant_video_summary, R.string.assistant_light_summary,
                R.string.assistant_focus_summary, R.string.assistant_panel_light_summary,
                R.string.assistant_camera2_summary,
            ),
            switches.map { it.summaryRes },
        )
    }
}
