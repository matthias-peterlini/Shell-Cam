package org.shellcam.core

/** Input and output conventions shared by salient-object models such as U2-Net. */
object SubjectTensor {
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /** RGB scaled by the brightest value, then normalised with the ImageNet statistics. */
    fun encode(frame: RgbFrame, channelsFirst: Boolean): FloatArray {
        val n = frame.pixels.size
        var peak = 1
        for (p in frame.pixels) peak = maxOf(peak, p shr 16 and 255, p shr 8 and 255, p and 255)
        val out = FloatArray(n * 3)
        for (i in 0 until n) for (c in 0..2) {
            val v = (frame.pixels[i] shr (16 - 8 * c) and 255) / peak.toFloat()
            out[if (channelsFirst) c * n + i else i * 3 + c] = (v - MEAN[c]) / STD[c]
        }
        return out
    }

    /** Merges the maps a model returns (U2-Net has one per depth) into a single mask. */
    fun decode(maps: List<FloatArray>, width: Int, height: Int): Mask {
        require(maps.isNotEmpty())
        val mean = FloatArray(width * height) { i -> var s = 0f; for (m in maps) s += m[i]; s / maps.size }
        val low = mean.min()
        val high = mean.max()
        require(low.isFinite() && high.isFinite()) { "model returned invalid numbers" }
        // Models without a final sigmoid return raw scores: stretch them to 0..1.
        if (low < -0.01f || high > 1.01f) for (i in mean.indices) mean[i] = if (high > low) (mean[i] - low) / (high - low) else 0f
        return Mask(width, height, mean)
    }
}
