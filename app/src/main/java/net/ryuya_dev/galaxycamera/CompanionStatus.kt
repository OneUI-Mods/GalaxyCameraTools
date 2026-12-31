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
    ACTIVE, UPDATE_AVAILABLE, PENDING_REBOOT, NO_METAMODULE, MOUNT_FAILED, PATCH_FAILED,
    BOOT_TIMEOUT, REGISTRATION_FAILED, PENDING_MOUNT, STOCK_ACTIVE, NOT_INSTALLED,
}

/** 再起動前は旧版のプロパティが残るため、導入済みの更新を最優先する。 */
internal object CompanionStatus {
    const val HAL = "debug.galaxycameratools.tele3x_hal"
    const val STATE = "${HAL}_state"
    const val VERSION = "${HAL}_ver"
    const val PROCESS = "${HAL}_proc"
    val keys = listOf(HAL, STATE, VERSION, PROCESS)

    fun isActive(read: (String) -> String?): Boolean = read(HAL) == "1" && read(STATE) == "active"

    fun formatVersion(versionName: String): String = "v" + versionName.trim().trimStart('v', 'V')

    fun installedVersion(props: Map<String, String>): Int =
        props[VERSION]?.toIntOrNull()?.takeIf { it > 0 } ?: 0

    fun shouldAutoUpdate(props: Map<String, String>, bundledVersionCode: Int, pendingReboot: Boolean): Boolean =
        !pendingReboot && installedVersion(props) in 1 until bundledVersionCode

    fun state(props: Map<String, String>, bundledVersionCode: Int, pendingReboot: Boolean): CompanionState {
        val state = props[STATE]
        return when {
            pendingReboot -> CompanionState.PENDING_REBOOT
            shouldAutoUpdate(props, bundledVersionCode, pendingReboot) -> CompanionState.UPDATE_AVAILABLE
            isActive(props::get) && installedVersion(props) >= bundledVersionCode ->
                CompanionState.ACTIVE
            state == "no_metamodule" -> CompanionState.NO_METAMODULE
            // 同梱版は起動待ちのタイムアウトをマウント失敗の詳細として記録する。
            state == "boot_timeout" || (state == "mount_failed" && props[PROCESS] == "boot_timeout") ->
                CompanionState.BOOT_TIMEOUT
            state == "registration_failed" -> CompanionState.REGISTRATION_FAILED
            state == "mount_failed" -> CompanionState.MOUNT_FAILED
            state == "patch_failed" -> CompanionState.PATCH_FAILED
            state == "pending_mount" -> CompanionState.PENDING_MOUNT
            state == "stock_active" -> CompanionState.STOCK_ACTIVE
            else -> CompanionState.NOT_INSTALLED
        }
    }
}
