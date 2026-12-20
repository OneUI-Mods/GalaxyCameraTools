package net.ryuya_dev.galaxycamera

internal data class CompanionStage(
    val stagedVersionCode: Int,
    val stagedBootCount: Int,
    val noMetamoduleWarning: Boolean = false,
) {
    fun isPendingReboot(currentBootCount: Int, bundledVersionCode: Int): Boolean =
        stagedVersionCode >= bundledVersionCode && stagedBootCount == currentBootCount
}

internal enum class CompanionState {
    ACTIVE, UPDATE_AVAILABLE, PENDING_REBOOT, MOUNT_FAILED, PATCH_FAILED, STOCK_ACTIVE, NOT_INSTALLED,
}

/** 再起動前は旧版のプロパティが残るため、導入済みの更新を最優先する。 */
internal object CompanionStatus {
    const val HAL = "debug.galaxycameratools.tele3x_hal"
    const val STATE = "${HAL}_state"
    const val VERSION = "${HAL}_ver"
    const val PROCESS = "${HAL}_proc"
    val keys = listOf(HAL, STATE, VERSION, PROCESS)

    fun installedVersion(props: Map<String, String>): Int =
        props[VERSION]?.toIntOrNull()?.takeIf { it > 0 } ?: 0

    fun shouldAutoUpdate(props: Map<String, String>, bundledVersionCode: Int, pendingReboot: Boolean): Boolean =
        !pendingReboot && installedVersion(props) in 1 until bundledVersionCode

    fun state(props: Map<String, String>, bundledVersionCode: Int, pendingReboot: Boolean): CompanionState =
        when {
            pendingReboot -> CompanionState.PENDING_REBOOT
            shouldAutoUpdate(props, bundledVersionCode, pendingReboot) -> CompanionState.UPDATE_AVAILABLE
            props[STATE] == "active" && props[HAL] == "1" && installedVersion(props) >= bundledVersionCode ->
                CompanionState.ACTIVE
            props[STATE] == "mount_failed" -> CompanionState.MOUNT_FAILED
            props[STATE] == "patch_failed" -> CompanionState.PATCH_FAILED
            props[STATE] == "stock_active" -> CompanionState.STOCK_ACTIVE
            else -> CompanionState.NOT_INSTALLED
        }
}
