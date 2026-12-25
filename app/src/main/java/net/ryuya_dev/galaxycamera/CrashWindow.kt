package net.ryuya_dev.galaxycamera

import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardState
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/** 通常の再起動を除外し、最初のクラッシュから固定の 2 分間で集計する。 */
object CrashWindow {
    private const val MAX_STRIKES = 3
    private const val WINDOW_MS = 120_000L

    internal fun afterOperation(operation: Long, exitTimestamp: Long): Boolean =
        exitTimestamp >= operation && exitTimestamp - operation < WINDOW_MS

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
        val current = CrashGuardState(
            moduleVersion = 1,
            scopeSignature = "window",
            strikes = count.coerceAtLeast(0),
            disabled = false,
            lastAttemptAtMs = started,
            windowStartAtMs = started,
        )
        fun advance(state: CrashGuardState) = CrashGuardPolicy.evaluateBegin(
            current = state,
            moduleVersion = state.moduleVersion,
            scopeSignature = state.scopeSignature,
            nowMs = now,
            maxStrikes = MAX_STRIKES,
            // 共通判定は上限を含むため、ちょうど 2 分で次の窓に切り替える。
            strikeWindowMs = WINDOW_MS - 1L,
        )
        val (allowed, next) = advance(current)
        if (allowed) return State(next.windowStartAtMs, next.strikes)

        // 上限到達後は共通判定が時間窓を調べずに止まるため、窓の継続だけを再判定する。
        val (_, window) = advance(current.copy(strikes = 1))
        return State(window.windowStartAtMs, if (window.strikes == 1) 1 else count + 1)
    }

    @JvmRecord
    data class State(val started: Long, val count: Int) {
        fun blocked(): Boolean {
            return count >= MAX_STRIKES
        }

        override fun toString(): String = "State[started=$started, count=$count]"
    }
}
