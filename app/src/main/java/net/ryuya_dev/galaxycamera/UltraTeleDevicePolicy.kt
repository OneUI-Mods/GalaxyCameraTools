package net.ryuya_dev.galaxycamera

/** 同じ背面論理カメラで切り替えられる物理レンズだけを組み合わせる。 */
internal object UltraTeleDevicePolicy {
    enum class Support(val skipTele: Boolean, val macro: Boolean) {
        NONE(false, false),
        TELE(true, false),
        TELE_AND_MACRO(true, true),
    }

    data class RearCamera(val ratio: Float?, val physicalIds: Set<String>)

    fun detect(cameraIds: Array<out String>, readRear: (String) -> RearCamera?): Support {
        fun read(id: String) = runCatching { readRear(id) }.getOrNull()
        var support = Support.NONE
        for (id in cameraIds) {
            val logical = read(id) ?: continue
            if (logical.physicalIds.size < 2) continue
            val reference = logical.ratio?.takeIf { it.isFinite() && it > 0f } ?: continue
            val zooms = logical.physicalIds.mapNotNull { physicalId ->
                if (physicalId == id) return@mapNotNull null
                val lens = read(physicalId) ?: return@mapNotNull null
                if (lens.physicalIds.isNotEmpty()) return@mapNotNull null
                lens.ratio?.div(reference)?.takeIf { it.isFinite() && it > 0f }
            }
            // 広角の実在も確認し、超広角と広角の間隔を望遠と誤認しない。
            if (zooms.none { it in 0.85f..1.2f } || zooms.none { it in ActiveLensClassifier.tele3xRange }) continue
            if (zooms.any { it in 0.45f..<0.85f }) return Support.TELE_AND_MACRO
            support = Support.TELE
        }
        return support
    }
}
