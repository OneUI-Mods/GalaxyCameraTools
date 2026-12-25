package net.ryuya_dev.galaxycamera

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import kotlin.jvm.JvmField
import kotlin.jvm.Synchronized

/** 更新前の有効期限を基準に、同じ状態で復帰した場合も通知する。 */
internal class CameraLightLease {
    private var available = false
    private var updatedAt = 0L
    var enabled = false
        private set

    fun active(now: Long) = available && now - updatedAt in 0L until 3_000L

    fun update(nextAvailable: Boolean, requested: Boolean, now: Long): Boolean {
        val nextEnabled = nextAvailable && requested
        val changed = nextAvailable != available || nextEnabled != enabled || (nextAvailable && !active(now))
        available = nextAvailable
        enabled = nextEnabled
        updatedAt = now
        return changed
    }
}

/** 呼び出し元を検証したライト操作だけを一時的に保持する。 */
class CameraLightRelay {
    private val lease = CameraLightLease()
    private var commandId: Long = 0
    private var commandedAt: Long = 0
    private var requestedEnabled: Boolean = false

    @Synchronized
    fun state(optionEnabled: Boolean): Bundle {
        val state = Bundle()
        state.putBoolean(
            "available",
            optionEnabled && lease.active(SystemClock.elapsedRealtime()),
        )
        state.putBoolean("enabled", lease.enabled)
        state.putLong("command_id", commandId)
        state.putLong("commanded_at", commandedAt)
        state.putBoolean("requested_enabled", requestedEnabled)
        return state
    }

    @Synchronized
    fun update(state: Bundle): Boolean =
        lease.update(state.getBoolean("available"), state.getBoolean("enabled"), SystemClock.elapsedRealtime())

    @Synchronized
    fun request(nextEnabled: Boolean, optionEnabled: Boolean): Boolean {
        if (!state(optionEnabled).getBoolean("available")) return false
        requestedEnabled = nextEnabled
        commandId++
        commandedAt = SystemClock.elapsedRealtime()
        return true
    }

    companion object {
        @JvmField val STATE_URI: Uri? = Uri.withAppendedPath(ConfigProvider.URI, "light_state")
        @JvmField val COMMAND_URI: Uri? = Uri.withAppendedPath(ConfigProvider.URI, "light_command")
    }
}
