package net.ryuya_dev.galaxycamera

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import dev.ryuya.xposedkit.AppCrashGuard
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executor
import kotlin.jvm.Synchronized

/**
 * モジュール介入後の確定クラッシュを計上する保護ガード。
 *
 * - モジュールバージョン・ホスト APK バージョン・OS フィンガープリントの変化時は自動解除する。
 * - 手動リセット ([reset]) 時も現在のバージョン情報を保持し、直後の初回クラッシュ取りこぼしを防ぐ。
 * - [arm] の永続化 (`commit()`) はバックグラウンド専用単一スレッドへ逃がし、
 *   UI／カメラ操作経路のフレーム落ちを防止する。
 */
@SuppressLint("ApplySharedPref") // クラッシュ直前の状態永続化に同期 commit を使用する。
class CrashGuard internal constructor(
    private val prefs: SharedPreferences,
    private val persistenceExecutor: Executor,
    private val moduleVersion: Int,
    private val hostVersion: Long,
    private val fingerprint: String,
    private val pidProvider: () -> Int,
    private val nowProvider: () -> Long,
    private val exitReasonsProvider: (previousPid: Int) -> List<ExitRecord>,
    private val ownsExecutor: Boolean = false,
) {
    /** `ApplicationExitInfo` から抽出した終了情報（ユニットテスト注入用）。 */
    internal data class ExitRecord(
        val reason: Int,
        val importance: Int,
        val description: String?,
        val timestamp: Long,
    )

    private val persistLock = Any()
    @Volatile private var blocked: Boolean
    @Volatile private var resetEpoch: Long = 0L
    private var armedAt: Long = 0L
    private var retired = false

    constructor(context: Context) : this(
        prefs = guardPreferences(context),
        persistenceExecutor = BackgroundExecutors.serial("GalaxyCameraGuardIo", daemon = true),
        ownsExecutor = true,
        moduleVersion = BuildConfig.VERSION_CODE,
        hostVersion =
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
            }.getOrDefault(0L),
        fingerprint = Build.FINGERPRINT ?: "",
        pidProvider = Process::myPid,
        nowProvider = System::currentTimeMillis,
        exitReasonsProvider = { previousPid ->
            val am = context.getSystemService(ActivityManager::class.java)
            am?.getHistoricalProcessExitReasons(context.packageName, previousPid, 4)
                .orEmpty()
                .map { exit ->
                    ExitRecord(
                        reason = exit.reason,
                        importance = exit.importance,
                        description = exit.description,
                        timestamp = exit.timestamp,
                    )
                }
        },
    )

    init {
        val savedModuleVersion = prefs.getInt(KEY_MODULE_VERSION, 0)
        val savedHostVersion = prefs.getLong(KEY_HOST_VERSION, 0L)
        val savedFingerprint = prefs.getString(KEY_FINGERPRINT, "") ?: ""
        val versionChanged =
            savedModuleVersion != moduleVersion ||
                (savedHostVersion > 0L && hostVersion > 0L && savedHostVersion != hostVersion) ||
                (savedFingerprint.isNotEmpty() && fingerprint.isNotEmpty() && savedFingerprint != fingerprint)
        if (versionChanged) {
            val savedReset = prefs.getString(KEY_RESET, "")
            prefs
                .edit()
                .clear()
                .putString(KEY_RESET, savedReset)
                .putInt(KEY_MODULE_VERSION, moduleVersion)
                .putLong(KEY_HOST_VERSION, hostVersion)
                .putString(KEY_FINGERPRINT, fingerprint)
                .commit()
        } else if (savedFingerprint.isEmpty() && fingerprint.isNotEmpty()) {
            // 既存アップグレード時は次回以降の OS 更新検知に備えてフィンガープリントのみ補完する。
            prefs.edit().putString(KEY_FINGERPRINT, fingerprint).commit()
        }
        blocked = prefs.getBoolean(KEY_BLOCKED, false)
        val last = prefs.getLong(KEY_OPERATION, 0L)
        val previous = prefs.getInt(KEY_PID, -1)
        if (previous != pidProvider() && previous > 0 && last > 0L) {
            for (exit in exitReasonsProvider(previous)) {
                if (
                    !CrashWindow.afterOperation(last, exit.timestamp) ||
                        exit.timestamp <= prefs.getLong(KEY_CONSUMED, 0L)
                ) {
                    continue
                }
                if (CrashWindow.isCountedCrash(exit.reason, exit.importance, exit.description)) {
                    val window =
                        CrashWindow.record(
                            exit.timestamp,
                            prefs.getLong(KEY_WINDOW, 0L),
                            prefs.getInt(KEY_COUNT, 0),
                        )
                    blocked = blocked or window!!.blocked()
                    prefs
                        .edit()
                        .putInt(KEY_COUNT, window.count)
                        .putLong(KEY_WINDOW, window.started)
                        .putLong(KEY_CONSUMED, exit.timestamp)
                        .putBoolean(KEY_BLOCKED, blocked)
                        .commit()
                }
                break
            }
        }
    }

    fun allowed(): Boolean = !blocked

    /**
     * 手動リセットトークンを適用して保護状態を解除する。
     * 現在のモジュール／ホストバージョンおよび OS フィンガープリントを必ず再保存し、
     * 次回起動時の初回クラッシュ記録が `versionChanged` で消去されないようにする。
     */
    @Synchronized
    fun reset(token: String) {
        if (token.isEmpty() || token == prefs.getString(KEY_RESET, "")) return
        synchronized(persistLock) {
            resetEpoch++
            val committed =
                prefs
                    .edit()
                    .clear()
                    .putString(KEY_RESET, token)
                    .putInt(KEY_MODULE_VERSION, moduleVersion)
                    .putLong(KEY_HOST_VERSION, hostVersion)
                    .putString(KEY_FINGERPRINT, fingerprint)
                    .commit()
            if (!committed) {
                blocked = true
                return
            }
            blocked = false
            armedAt = 0L
        }
    }

    /**
     * モジュール介入開始を記録する。
     * 30 秒以内の連続呼び出しを間引き、ディスクへの `commit()` はバックグラウンド専用単一スレッドへ逃がす。
     */
    @Synchronized
    fun arm() {
        if (retired) return
        check(!blocked) { "Crash protection" }
        val now = nowProvider()
        if (armedAt != 0L && now >= armedAt && now - armedAt < ARM_DEBOUNCE_MS) return
        armedAt = now
        val epoch = resetEpoch
        val pid = pidProvider()
        persistenceExecutor.execute {
            persistArmed(epoch, pid, now)
        }
    }

    /** 退役後の記録を防ぎ、テストなどから借りた実行先は停止しない。 */
    @Synchronized
    internal fun retire() {
        retired = true
        synchronized(persistLock) { resetEpoch++ }
        if (ownsExecutor) (persistenceExecutor as java.util.concurrent.ExecutorService).shutdownNow()
    }

    private fun persistArmed(epoch: Long, pid: Int, operationTime: Long) {
        synchronized(persistLock) {
            if (resetEpoch != epoch || blocked) return
            val committed =
                prefs
                    .edit()
                    .putInt(KEY_PID, pid)
                    .putLong(KEY_OPERATION, operationTime)
                    .commit()
            if (!committed) {
                blocked = true
            }
        }
    }

    companion object {
        /** 画面録画とスクリーンショットが互いの介入時刻やプロセス ID を上書きしないようにする。 */
        internal fun preferencesName(processName: String): String =
            if (processName == CameraHostPolicy.RECORDER_PROCESS) "galaxycamera.guard.screenrecorder"
            else "galaxycamera.guard"

        private fun guardPreferences(context: Context): SharedPreferences =
            context.getSharedPreferences(preferencesName(Application.getProcessName()), Context.MODE_PRIVATE)

        private fun savedResetToken(context: Context): String =
            guardPreferences(context).getString(KEY_RESET, "").orEmpty()

        internal fun startupGuardFileName(processName: String): String =
            "galaxycamera.startup.${processName.replace(':', '_')}.properties"

        // 起動中の試行は、介入後に終了理由を確認できたクラッシュとは別に管理する。
        private val startupGuard by lazy {
            AppCrashGuard(startupGuardFileName(Application.getProcessName()), "GalaxyCameraTools")
        }

        /** 未設定の世代を 0 とし、同じトークンからはプロセス再起動後も同じ正の世代を得る。 */
        internal fun resetEpochFromToken(token: String): Long {
            if (token.isEmpty()) return 0L
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
            return (ByteBuffer.wrap(digest).long and Long.MAX_VALUE).coerceAtLeast(1L)
        }

        internal fun beginStartupAttempt(context: Context, resetToken: String = savedResetToken(context)): Boolean =
            startupGuard.beginAttempt(context, BuildConfig.VERSION_CODE, resetEpoch = resetEpochFromToken(resetToken))

        internal fun markStartupHealthy(context: Context, resetToken: String = savedResetToken(context)) {
            startupGuard.markHealthy(context, BuildConfig.VERSION_CODE, resetEpoch = resetEpochFromToken(resetToken))
        }

        internal fun syncStartupResetEpoch(context: Context, resetToken: String) {
            if (resetToken.isEmpty()) return
            startupGuard.syncResetEpoch(context, BuildConfig.VERSION_CODE, resetEpoch = resetEpochFromToken(resetToken))
        }

        private const val ARM_DEBOUNCE_MS: Long = 30_000L
        private const val KEY_MODULE_VERSION = "moduleVersion"
        private const val KEY_HOST_VERSION = "hostVersion"
        private const val KEY_FINGERPRINT = "fingerprint"
        private const val KEY_RESET = "reset"
        private const val KEY_BLOCKED = "blocked"
        private const val KEY_OPERATION = "operation"
        private const val KEY_PID = "pid"
        private const val KEY_CONSUMED = "consumed"
        private const val KEY_WINDOW = "window"
        private const val KEY_COUNT = "count"
    }
}
