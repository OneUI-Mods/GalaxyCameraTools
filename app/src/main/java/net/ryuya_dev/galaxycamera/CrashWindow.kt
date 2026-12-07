package net.ryuya_dev.galaxycamera

import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/* Fixed two-minute windows: normal restarts never enter this ledger. */
object CrashWindow {
    /** `ApplicationExitInfo.REASON_CRASH` の定数値。 */
    const val REASON_CRASH: Int = 4

    /** `ApplicationExitInfo.REASON_CRASH_NATIVE` の定数値。 */
    const val REASON_CRASH_NATIVE: Int = 5

    /** `ApplicationExitInfo.REASON_ANR` の定数値。 */
    const val REASON_ANR: Int = 6

    /** `ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE` の定数値。 */
    const val IMPORTANCE_VISIBLE: Int = 200

    /**
     * プロセス終了理由をクラッシュ保護の計上対象に含めるか判定する。
     *
     * バックグラウンドブロードキャスト受信中などの非可視 ANR（`bg anr`）は
     * カメラ操作起因のクラッシュループと誤認しないよう除外する。
     */
    @JvmStatic
    fun isCountedCrash(reason: Int, importance: Int, description: String?): Boolean {
        if (reason == REASON_CRASH || reason == REASON_CRASH_NATIVE) return true
        if (reason == REASON_ANR) {
            val isBackgroundAnr =
                importance > IMPORTANCE_VISIBLE ||
                    description?.trimStart()?.startsWith("bg anr", ignoreCase = true) == true
            return !isBackgroundAnr
        }
        return false
    }

    @JvmStatic
    fun record(now: Long, started: Long, count: Int): CrashWindow.State? {
        if (now < started || now - started >= 120000 || count <= 0) return CrashWindow.State(now, 1)
        return CrashWindow.State(started, count + 1)
    }

    @JvmRecord
    data class State(val started: Long, val count: Int) {
        fun blocked(): Boolean {
            return count >= 3
        }

        override fun toString(): String = "State[started=$started, count=$count]"
    }
}
