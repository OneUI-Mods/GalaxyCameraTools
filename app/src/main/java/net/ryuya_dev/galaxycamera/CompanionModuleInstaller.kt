package net.ryuya_dev.galaxycamera

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

internal data class RootResult(val success: Boolean, val output: String, val rootDenied: Boolean = false)

internal data class InstallResult(
    val success: Boolean,
    val output: String,
    val noMetamoduleWarning: Boolean,
    val rootDenied: Boolean,
) {
    constructor(result: RootResult) : this(
        result.success, result.output, result.output.contains("No mount metamodule", ignoreCase = true), result.rootDenied,
    )
}

internal object CompanionModuleInstaller {
    private const val ASSET = "companion/skip_tele_3x_companion.zip"
    private const val VERSION = "stagedVersionCode"
    private const val BOOT = "stagedBootCount"
    private const val NO_METAMODULE = "stagedNoMetamoduleWarning"
    private const val ROOT_MARKER = "GCAM_ROOT_GRANTED"

    private fun preferences(context: Context) =
        context.getSharedPreferences("companion_install", Context.MODE_PRIVATE)

    private fun bootCount(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun pendingStage(context: Context): CompanionStage? {
        val prefs = preferences(context)
        val stage = CompanionStage(
            prefs.getInt(VERSION, 0), prefs.getInt(BOOT, -1), prefs.getBoolean(NO_METAMODULE, false),
        )
        return stage.takeIf { it.isPendingReboot(bootCount(context), BuildConfig.COMPANION_VERSION_CODE) }
    }

    /** 導入と待機状態の記録だけを行う。再起動は画面上の確認後に別途実行する。 */
    @SuppressLint("ApplySharedPref")
    fun installBundled(context: Context): InstallResult {
        val zip = File(context.cacheDir, ASSET)
        return try {
            zip.parentFile?.mkdirs()
            context.assets.open(ASSET).use { input -> zip.outputStream().use { input.copyTo(it) } }
            val result = InstallResult(runRoot(installCommand(zip), 150))
            if (result.success) {
                // プロセス終了後も同じ起動中は再起動待ちと注意文を一緒に復元する。
                preferences(context).edit()
                    .putInt(VERSION, BuildConfig.COMPANION_VERSION_CODE)
                    .putInt(BOOT, bootCount(context))
                    .putBoolean(NO_METAMODULE, result.noMetamoduleWarning)
                    .commit()
            }
            result
        } catch (e: Exception) {
            InstallResult(RootResult(false, e.toString()))
        } finally {
            zip.delete()
        }
    }

    fun rebootDevice(): RootResult = runRoot("svc power reboot || reboot", 30)

    internal fun installCommand(zip: File): String {
        val source = zip.absolutePath.replace("'", "'\\''")
        return $$"""
            TMP_ZIP=/data/local/tmp/gcam_companion_install.zip
            if [ -d "$TMP_ZIP" ] && [ ! -L "$TMP_ZIP" ]; then
                echo "Temporary path is a directory: $TMP_ZIP" >&2
                exit 1
            fi
            rm -f "$TMP_ZIP" || exit 1
            old_mask=$(umask)
            umask 077
            set -C
            {
                trap 'rm -f "$TMP_ZIP"' EXIT
                trap 'exit 1' HUP INT TERM
                cat '$$source'
            } > "$TMP_ZIP" || exit 1
            set +C
            umask "$old_mask"
            chmod 0600 "$TMP_ZIP" || exit 1

            if [ -x /data/adb/ksud ]; then
                set -- /data/adb/ksud module install "$TMP_ZIP"
            elif [ -x /data/adb/ksu/bin/ksud ]; then
                set -- /data/adb/ksu/bin/ksud module install "$TMP_ZIP"
            elif [ -x /data/adb/apd ]; then
                set -- /data/adb/apd module install "$TMP_ZIP"
            elif [ -x /data/adb/ap/bin/apd ]; then
                set -- /data/adb/ap/bin/apd module install "$TMP_ZIP"
            elif command -v magisk >/dev/null 2>&1; then
                set -- magisk --install-module "$TMP_ZIP"
            elif [ -x /data/adb/magisk/magisk ]; then
                set -- /data/adb/magisk/magisk --install-module "$TMP_ZIP"
            else
                echo "No module installer found (KernelSU, APatch, Magisk)." >&2
                exit 1
            fi
            timeout -k 5 90 "$@"
        """.trimIndent()
    }

    internal class Output(stream: InputStream) {
        var timedOut = false
            private set
        private val bytes = ByteArrayOutputStream()
        private val reader = FutureTask {
            runCatching {
                stream.use {
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = it.read(buffer)
                        if (count < 0) break
                        // 上限以降もパイプを空にし、出力待ちでインストーラが停止するのを防ぐ。
                        val keep = minOf(count, 64 * 1024 - bytes.size())
                        if (keep > 0) bytes.write(buffer, 0, keep)
                    }
                }
            }
            Unit
        }

        init {
            thread(isDaemon = true, name = "CompanionOutput") { reader.run() }
        }

        fun collect(timeoutMs: Long = 2000): String {
            try {
                reader.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                // 子孫がパイプを保持していても、取得済みのマーカーと終了コードを使う。
                timedOut = true
                reader.cancel(true)
            } catch (_: Exception) {
                reader.cancel(true)
            }
            return bytes.toString("UTF-8")
        }
    }

    /** 出力が未完了ならマーカーの欠落だけで拒否と断定せず、成功には必ず権限取得を要求する。 */
    internal fun rootResult(exitCode: Int, out: String, err: String, timedOut: Boolean): RootResult {
        val granted = ROOT_MARKER in out.lineSequence()
        val output = (out.replace(ROOT_MARKER, "").trim() + "\n" + err.trim()).trim()
        return RootResult(granted && exitCode == 0, output, rootDenied = !granted && !timedOut)
    }

    private fun runRoot(command: String, timeoutSeconds: Long): RootResult {
        // su が拒否された場合と、権限取得後にインストーラが失敗した場合を区別する。
        val script = "[ \"\$(id -u)\" = 0 ] || exit 1\necho $ROOT_MARKER\n$command"
        val process = try {
            ProcessBuilder("su", "-c", script).start()
        } catch (e: Exception) {
            return RootResult(false, e.toString(), rootDenied = true)
        }
        return try {
            process.outputStream.close()
            val stdout = Output(process.inputStream)
            val stderr = Output(process.errorStream)
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                stdout.collect()
                stderr.collect()
                return RootResult(false, "su timed out")
            }
            // 子プロセスがパイプを継承していても無期限には待たない。
            val exitCode = process.exitValue()
            val out = stdout.collect()
            val err = stderr.collect()
            rootResult(exitCode, out, err, stdout.timedOut)
        } catch (e: Exception) {
            process.destroyForcibly()
            RootResult(false, e.toString())
        }
    }
}
