package net.ryuya_dev.galaxycamera

import java.util.Locale

/** 背面のデュアル望遠を優先し、レンズ構成を取得できない場合だけ型番で判定する。 */
internal object UltraTeleDevicePolicy {
    /** 物理レンズを測定した結果と、測定自体ができない場合を区別する。 */
    enum class HardwareProbe { SUPPORTED, UNSUPPORTED, UNAVAILABLE }

    private val s21Ultra = Regex("^SM-G998[A-Z0-9]*$")
    private val newerUltra = Regex("^SM-S9[0-9]8[A-Z0-9]*$")
    private val docomoUltra = Regex("^SC-52[B-Z]$")
    private val auUltra = setOf("SCG14", "SCG20", "SCG26", "SCG32", "SCG38")

    fun isSamsungBrand(manufacturer: String?, brand: String?): Boolean =
        manufacturer.equals("samsung", ignoreCase = true) || brand.equals("samsung", ignoreCase = true)

    /** 海外版、国内 SIM フリー版および国内キャリア版の S21 Ultra 以降を判定する。 */
    fun isSupportedUltraModel(model: String?, manufacturer: String?, brand: String?): Boolean {
        if (!isSamsungBrand(manufacturer, brand)) return false
        val normalized = model?.trim()?.uppercase(Locale.ROOT) ?: return false
        return s21Ultra.matches(normalized) || newerUltra.matches(normalized) ||
            docomoUltra.matches(normalized) || normalized in auUltra
    }

    /** 測定の成否が不明な場合は、検出済みの望遠域が空なら型番を使う。 */
    fun isSupportedDevice(
        manufacturer: String?,
        brand: String?,
        model: String?,
        detectedRearLogicalBands: Collection<Tele3xSkipPolicy.TeleBand>,
    ): Boolean =
        isSupportedDevice(
            manufacturer,
            brand,
            model,
            if (detectedRearLogicalBands.isNotEmpty()) HardwareProbe.SUPPORTED else HardwareProbe.UNAVAILABLE,
        )

    /** 構成を読み取れた端末では、型番にかかわらず実際の望遠レンズの有無に従う。 */
    fun isSupportedDevice(
        manufacturer: String?,
        brand: String?,
        model: String?,
        hardwareProbe: HardwareProbe,
    ): Boolean =
        isSamsungBrand(manufacturer, brand) &&
            when (hardwareProbe) {
                HardwareProbe.SUPPORTED -> true
                HardwareProbe.UNSUPPORTED -> false
                HardwareProbe.UNAVAILABLE -> isSupportedUltraModel(model, manufacturer, brand)
            }
}
