package org.shellcam.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Classical visual saliency: how much each pixel differs from its surroundings in
 * brightness and in two colour-opponent channels, at several scales. No model needed,
 * so the coach still works on scenes the object detector does not understand.
 */
class SaliencyMap private constructor(val width: Int, val height: Int, val values: FloatArray) {
    val integral = Integral(width, height, values)
    val total = integral.sum(0, 0, width, height)

    /** Bounding box of the strongest connected region, or null when nothing stands out. */
    fun mainRegion(): Box? {
        val peak = values.max()
        val mean = (total / values.size).toFloat()
        if (peak <= 0f || peak < mean * 2.5f) return null
        val threshold = max(peak * 0.35f, mean * 1.5f)
        val seen = BooleanArray(values.size)
        val stack = IntArray(values.size)
        var best: Box? = null
        var bestMass = 0f
        for (start in values.indices) {
            if (seen[start] || values[start] < threshold) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var mass = 0f
            var x0 = width; var x1 = 0; var y0 = height; var y1 = 0
            while (top > 0) {
                val i = stack[--top]
                val x = i % width
                val y = i / width
                mass += values[i]
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                fun visit(j: Int) {
                    if (!seen[j] && values[j] >= threshold) { seen[j] = true; stack[top++] = j }
                }
                if (x > 0) visit(i - 1)
                if (x < width - 1) visit(i + 1)
                if (y > 0) visit(i - width)
                if (y < height - 1) visit(i + width)
            }
            if (mass > bestMass) {
                bestMass = mass
                best = Box(x0 / width.toFloat(), y0 / height.toFloat(), (x1 + 1f) / width, (y1 + 1f) / height)
            }
        }
        // A region covering most of the picture is texture, not a subject.
        return best?.takeIf { it.area in 0.002f..0.6f }
    }

    companion object {
        fun of(frame: RgbFrame): SaliencyMap {
            val w = frame.width
            val h = frame.height
            val n = w * h
            val channels = Array(3) { FloatArray(n) }
            for (i in 0 until n) {
                val p = frame.pixels[i]
                val r = (p shr 16 and 255) / 255f
                val g = (p shr 8 and 255) / 255f
                val b = (p and 255) / 255f
                channels[0][i] = (r + g + b) / 3
                channels[1][i] = r - g
                channels[2][i] = b - (r + g) / 2
            }
            val out = FloatArray(n)
            val side = min(w, h)
            for (c in channels) {
                val sat = Integral(w, h, c)
                for (radius in intArrayOf(side / 8, side / 4, side / 2)) for (y in 0 until h) for (x in 0 until w) {
                    val center = sat.mean(x - 1, y - 1, x + 2, y + 2)
                    val around = sat.mean(x - radius, y - radius, x + radius + 1, y + radius + 1)
                    out[y * w + x] += abs(center - around).toFloat()
                }
            }
            val smooth = Integral(w, h, out)
            val r = max(1, side / 40)
            val blurred = FloatArray(n) { smooth.mean(it % w - r, it / w - r, it % w + r + 1, it / w + r + 1).toFloat() }
            // Remove the background level, then favour the centre slightly.
            val mean = blurred.average().toFloat()
            for (y in 0 until h) for (x in 0 until w) {
                val dx = (x + 0.5f) / w - 0.5f
                val dy = (y + 0.5f) / h - 0.5f
                val prior = 1f - 0.5f * sqrt(dx * dx + dy * dy)
                val i = y * w + x
                blurred[i] = max(0f, blurred[i] - mean * 0.8f) * prior
            }
            return SaliencyMap(w, h, blurred)
        }
    }
}
