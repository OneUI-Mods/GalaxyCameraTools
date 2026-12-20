package net.ryuya_dev.galaxycamera

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

internal enum class CompanionOperation { INSTALL, UPDATE, REBOOT }

internal data class CompanionProgress(val operation: CompanionOperation? = null, val errorRes: Int? = null)

/** 画面再生成中も処理を継続し、再開した画面にだけ結果を通知する。 */
internal object CompanionSession {
    private val executor = BackgroundExecutors.serial("CompanionInstaller")
    private val progress = MutableLiveData(CompanionProgress())
    val updates: LiveData<CompanionProgress> = progress
    val busy: Boolean get() = progress.value?.operation != null
    private var autoUpdateAttempted = false

    /** 開始判定と処理中への切り替えはメインスレッドでまとめて行う。 */
    fun install(context: Context, update: Boolean, automatic: Boolean = false) {
        if (busy || (automatic && (!update || autoUpdateAttempted))) return
        if (CompanionModuleInstaller.pendingStage(context) != null) return
        if (update) autoUpdateAttempted = true
        val app = context.applicationContext
        progress.value = CompanionProgress(if (update) CompanionOperation.UPDATE else CompanionOperation.INSTALL)
        executor.execute {
            val result = CompanionModuleInstaller.installBundled(app)
            val error = when {
                result.success -> null
                result.rootDenied -> R.string.companion_root_denied
                else -> R.string.companion_install_failed
            }
            progress.postValue(CompanionProgress(errorRes = error))
        }
    }

    fun rebootAfterConfirmation(context: Context) {
        if (busy || CompanionModuleInstaller.pendingStage(context) == null) return
        progress.value = CompanionProgress(CompanionOperation.REBOOT)
        executor.execute {
            val result = CompanionModuleInstaller.rebootDevice()
            val error = when {
                result.success -> null
                result.rootDenied -> R.string.companion_root_denied
                else -> R.string.companion_reboot_failed
            }
            progress.postValue(CompanionProgress(errorRes = error))
        }
    }
}
