package net.ryuya_dev.galaxycamera

import android.annotation.SuppressLint

/** 端末やプロセスの制限でシステムプロパティを読めないときは未設定として扱う。 */
internal object SystemPropertyReader {
    @SuppressLint("PrivateApi")
    private val getter = runCatching {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java, String::class.java)
    }.getOrNull()

    fun get(key: String): String =
        runCatching { getter?.invoke(null, key, "") as? String }.getOrNull().orEmpty()
}
