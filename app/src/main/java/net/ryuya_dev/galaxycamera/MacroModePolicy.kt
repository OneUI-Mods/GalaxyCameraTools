package net.ryuya_dev.galaxycamera

/** 撮影モード一覧では空き枠を使い、撮影処理には写真モードだけを渡す。 */
internal object MacroModePolicy {
    const val MACRO_INITIAL_ZOOM_LEVEL = 600
    const val MACRO_MAX_ZOOM_LEVEL = 15000
    const val MACRO_SLOT_MODE_ID = 29
    const val PHOTO_MODE_ID = 0
    const val MACRO_SLOT_COMMAND_NAME = "SHOOTING_MODE_SUPER_SLOW_MOTION"
    const val PHOTO_COMMAND_NAME = "SHOOTING_MODE_PHOTO"

    private const val SECOND_TELE_COMMAND = "BACK_CAMERA_ZOOM_SECOND_TELE"
    private const val SECOND_TELE_X2_COMMAND = "BACK_CAMERA_ZOOM_SECOND_TELE_X2"

    // 超広角のまま拡大する。純正の 100 倍ボタンを除外し、同じコマンドを 15 倍に割り当てる。
    val MACRO_EXTRA_ZOOM_BUTTONS = listOf(
        5000 to SECOND_TELE_COMMAND,
        10000 to SECOND_TELE_X2_COMMAND,
        MACRO_MAX_ZOOM_LEVEL to "BACK_CAMERA_ZOOM_X100",
    )

    fun resolveInitialZoomLevel(stockZoomLevel: Int, macroActive: Boolean): Int =
        if (macroActive) MACRO_INITIAL_ZOOM_LEVEL else stockZoomLevel

    fun clampZoomLevel(stockMaxZoom: Int, macroActive: Boolean): Int =
        if (macroActive) minOf(stockMaxZoom, MACRO_MAX_ZOOM_LEVEL) else stockMaxZoom

    fun shouldKeepZoomButton(commandName: String): Boolean = when (commandName) {
        "BACK_CAMERA_ZOOM_WIDE", "BACK_CAMERA_ZOOM_NORMAL",
        "BACK_CAMERA_ZOOM_NORMAL_X2", "BACK_CAMERA_ZOOM_TELE",
        SECOND_TELE_COMMAND, SECOND_TELE_X2_COMMAND -> true
        else -> false
    }

    /** 純正の一覧にない倍率だけを昇順で返す。 */
    fun missingMacroZoomButtons(existingLevels: Collection<Int>): List<Pair<Int, String>> =
        MACRO_EXTRA_ZOOM_BUTTONS.filterNot { (level, _) -> level in existingLevels }

    /** 未対応のボタンは純正から null で渡される。順序と列挙型配列の実行時型を維持する。 */
    fun <T> filterZoomButtons(buttons: Array<T>): Array<T?> {
        val kept = buttons.filter { it is Enum<*> && shouldKeepZoomButton(it.name) }
        return buttons.copyOf(kept.size).also { result ->
            kept.forEachIndexed { index, value -> result[index] = value }
        }
    }

    // 設定の変更前には切替元、一覧の更新時には切替先の向きが渡される。
    fun isRearPhoto(modeId: Int, facing: Int, isFacingSwitch: Boolean = false): Boolean =
        modeId == PHOTO_MODE_ID && facing == (if (isFacingSwitch) 1 else 0)

    // 純正はキーの有無で前面対応を判定するため、front は空文字でも追加しない。
    fun buildMacroFeatureMap(): HashMap<String, Any> = hashMapOf(
        "back" to "SUPER_SLOW_MOTION",
        "enable" to "true",
        "more" to "false",
        "order" to "4",
        "info" to "-1",
        "big-info" to "false",
    )

    data class ModeTransition(
        val macroActive: Boolean,
        val engineModeId: Int,
        val forceSessionRebuild: Boolean,
        val skipModeChange: Boolean,
    )

    fun resolveModeTransition(
        currentMacroActive: Boolean,
        requestedModeId: Int,
        currentProviderModeId: Int,
        isFacingSwitch: Boolean,
    ): ModeTransition {
        val macro = requestedModeId == MACRO_SLOT_MODE_ID
        val engine = if (macro) PHOTO_MODE_ID else requestedModeId
        // 前後切替時は純正自身が再構成する。写真とマクロの往復だけ同一モード判定を外す。
        val samePhoto = engine == PHOTO_MODE_ID && currentProviderModeId == PHOTO_MODE_ID && !isFacingSwitch
        return ModeTransition(
            macroActive = macro,
            engineModeId = engine,
            forceSessionRebuild = samePhoto && macro != currentMacroActive,
            skipModeChange = samePhoto && macro && currentMacroActive,
        )
    }
}
