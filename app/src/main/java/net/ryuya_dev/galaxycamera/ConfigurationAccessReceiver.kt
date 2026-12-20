package net.ryuya_dev.galaxycamera

import android.Manifest
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** 受信側で UID を検証できるように、明示した宛先にだけ送信元情報を共有する。 */
internal fun requestConfigurationAccess(context: Context) {
    try {
        val request = Intent().setComponent(
            ComponentName(BuildConfig.APPLICATION_ID, "${BuildConfig.APPLICATION_ID}.ConfigurationAccessReceiver"),
        )
        context.sendBroadcast(
            request,
            null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
        )
    } catch (_: RuntimeException) {
        // 送信を拒否されてもホストの起動を妨げず、呼び出し元の再試行に任せる。
    }
}

internal data class ProviderGrants(val configFlags: Int, val dexKitFlags: Int)

/** 一般のカメラアプリには設定の読み取りだけを許可する。 */
internal fun providerGrants(name: String, cameraClient: Boolean): ProviderGrants? {
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    return when {
        name == ConfigProvider.SMART_CAPTURE -> ProviderGrants(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, 0)
        name in ConfigProvider.HOSTS.orEmpty() ->
            ProviderGrants(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, read)
        cameraClient -> ProviderGrants(read, 0)
        else -> null
    }
}

/** 送信元 UID に属するパッケージだけに、用途ごとの URI 権限を付与する。 */
class ConfigurationAccessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val sender = getSentFromUid()
        if (sender < 0 || sender / 100000 != 0) return
        val packages = context.packageManager.getPackagesForUid(sender) ?: return
        val cameraClient = sender >= 10000 &&
            context.checkPermission(Manifest.permission.CAMERA, -1, sender) == PackageManager.PERMISSION_GRANTED
        for (name in packages) {
            val grants = providerGrants(name, cameraClient) ?: continue
            context.grantUriPermission(name, ConfigProvider.URI, grants.configFlags)
            if (grants.dexKitFlags != 0) {
                context.grantUriPermission(
                    name,
                    Uri.parse("content://${BuildConfig.APPLICATION_ID}.dexkit/ready"),
                    grants.dexKitFlags,
                )
            }
        }
    }
}
