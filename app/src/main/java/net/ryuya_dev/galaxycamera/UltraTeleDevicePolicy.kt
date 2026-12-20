package net.ryuya_dev.galaxycamera

import java.util.Locale

/** 専用のカメラ HAL を搭載する Galaxy S26 Ultra だけを対象とする。 */
internal object UltraTeleDevicePolicy {
    private val s26UltraModel = Regex("^SM-S948[A-Z0-9]*$")

    fun isSamsungBrand(manufacturer: String?, brand: String?): Boolean =
        manufacturer.equals("samsung", ignoreCase = true) || brand.equals("samsung", ignoreCase = true)

    fun isSupportedDevice(
        manufacturer: String?,
        brand: String?,
        model: String?,
        device: String?,
        vendorDevice: String? = null,
    ): Boolean {
        if (!isSamsungBrand(manufacturer, brand)) return false
        // 国内キャリア独自の型番は端末コードで判定する。
        return device?.trim().equals("m3q", ignoreCase = true) ||
            vendorDevice?.trim().equals("m3q", ignoreCase = true) ||
            s26UltraModel.matches(model.orEmpty().trim().uppercase(Locale.ROOT))
    }
}
