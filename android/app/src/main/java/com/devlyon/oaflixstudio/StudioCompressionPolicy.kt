package com.devlyon.oaflixstudio

/** Pure, deterministic profile selection; video data is never buffered in memory. */
internal data class StudioVideoInfo(val width: Int, val height: Int, val durationMs: Long) {
    val aspectRatio: Double get() = width.toDouble() / height.toDouble()
    val orientation: String get() = when {
        aspectRatio < 0.95 -> "Portrait"
        aspectRatio > 1.05 -> "Landscape"
        else -> "Square"
    }
}

internal data class StudioCompressionPlan(
    val passthrough: Boolean,
    val width: Int,
    val height: Int,
    val videoBitrate: Int,
    val audioBitrate: Int,
    val resize: Boolean
)

internal object StudioCompressionPolicy {
    const val MAX_BYTES = 45_000_000L

    fun plan(
        info: StudioVideoInfo,
        sourceBytes: Long,
        fitLandscape: Boolean,
        constrained: Boolean,
        compatibility: Boolean
    ): StudioCompressionPlan {
        require(info.width > 0 && info.height > 0) { "Invalid video dimensions." }
        val padLandscape = fitLandscape && info.orientation != "Landscape"
        if (!padLandscape && sourceBytes in 1..MAX_BYTES) {
            return StudioCompressionPlan(true, info.width, info.height, 0, 0, false)
        }
        require(info.durationMs > 0) { "Could not read the video duration." }

        val shortEdge = if (compatibility) 480 else if (constrained) 720 else 1080
        val longEdge = if (compatibility) 854 else if (constrained) 1280 else 1920
        val maxWidth = if (!padLandscape && info.orientation == "Portrait") shortEdge else longEdge
        val maxHeight = if (!padLandscape && info.orientation == "Portrait") longEdge else shortEdge
        val scale = minOf(1.0, maxWidth.toDouble() / info.width, maxHeight.toDouble() / info.height)
        val width = if (padLandscape) longEdge else ((info.width * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val height = if (padLandscape) shortEdge else ((info.height * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val audioBitrate = if (compatibility) 96_000 else 128_000
        val cap = if (compatibility) 1_400_000 else if (constrained) 4_000_000 else 8_000_000
        val totalBitrate = (42_000_000L * 8.0 / (info.durationMs / 1000.0) * 0.94).toInt()
        val videoBitrate = (totalBitrate - audioBitrate).coerceIn(250_000, cap)
        return StudioCompressionPlan(false, width, height, videoBitrate, audioBitrate,
            padLandscape || width != info.width || height != info.height)
    }
}
