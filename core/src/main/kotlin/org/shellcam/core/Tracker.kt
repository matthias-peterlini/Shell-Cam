package org.shellcam.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the scanned scene is now: a point p of the scan sits at
 * `0.5 + (p - 0.5) * scale + (dx, dy)` in the current frame.
 */
data class Pose(val dx: Float, val dy: Float, val scale: Float, val confidence: Float) {
    fun map(b: Box) = Box(mapX(b.left), mapY(b.top), mapX(b.right), mapY(b.bottom))
    private fun mapX(x: Float) = 0.5f + (x - 0.5f) * scale + dx
    private fun mapY(y: Float) = 0.5f + (y - 0.5f) * scale + dy
}

/**
 * Keeps a chosen framing glued to the scene while the phone moves, by registering each
 * frame against the scanned one (coarse-to-fine zero-mean normalised cross-correlation).
 * Matching against the scan rather than the previous frame means errors never accumulate,
 * and normalisation makes it immune to auto-exposure changes.
 */
class SceneTracker(reference: LumaFrame) {
    private val width = reference.width
    private val height = reference.height
    private val fine = reference
    private val coarse = reference.shrink(FACTOR)
    private var last = Pose(0f, 0f, 1f, 1f)
    private var tracking = true

    /** Returns null when the scene cannot be recognised. */
    fun track(frame: LumaFrame): Pose? {
        require(frame.width == width && frame.height == height) { "frame size changed" }
        val small = frame.shrink(FACTOR)
        // Search near the last position first; look everywhere only when that fails.
        val near = if (tracking) search(small, NEAR) else null
        return (near?.let { refine(frame, it) } ?: refine(frame, search(small, null))).also {
            tracking = it != null
            if (it != null) last = it
        }
    }

    private class Match(val x: Int, val y: Int, val scale: Float, val score: Float)

    private fun search(small: LumaFrame, radius: Int?): Match {
        val rx = (coarse.width * MAX_SHIFT).toInt()
        val ry = (coarse.height * MAX_SHIFT).toInt()
        val lx = (last.dx * coarse.width).roundToInt()
        val ly = (last.dy * coarse.height).roundToInt()
        val xs = if (radius == null) -rx..rx else max(-rx, lx - radius)..min(rx, lx + radius)
        val ys = if (radius == null) -ry..ry else max(-ry, ly - radius)..min(ry, ly + radius)
        var best = Match(0, 0, 1f, -1f)
        for (step in -1..1) {
            val s = (last.scale * (1 + step * 0.06f)).coerceIn(0.7f, 1.4f)
            for (oy in ys) for (ox in xs) {
                val c = correlation(coarse, small, ox, oy, s, 1)
                if (c > best.score) best = Match(ox, oy, s, c)
            }
        }
        return best
    }

    private fun refine(frame: LumaFrame, m: Match): Pose? {
        if (m.score < 0.3f) return null
        val bs = m.scale
        val cx = m.x * FACTOR
        val cy = m.y * FACTOR
        var fb = -1f
        var fx = cx; var fy = cy; var fs = bs
        for (step in -1..1) {
            val s = bs * (1 + step * 0.02f)
            for (oy in cy - FACTOR..cy + FACTOR) for (ox in cx - FACTOR..cx + FACTOR) {
                val c = correlation(fine, frame, ox, oy, s, 3)
                if (c > fb) { fb = c; fx = ox; fy = oy; fs = s }
            }
        }
        if (fb < MIN_CONFIDENCE) return null
        return Pose(fx / width.toFloat(), fy / height.toFloat(), fs, fb)
    }

    private fun correlation(ref: LumaFrame, cur: LumaFrame, ox: Int, oy: Int, scale: Float, stride: Int): Float {
        val w = ref.width
        val h = ref.height
        var n = 0
        var sa = 0f; var sb = 0f; var saa = 0f; var sbb = 0f; var sab = 0f
        val inv = 1 / scale
        var y = 0
        while (y < h) {
            val ry = ((y - oy + 0.5f - h / 2f) * inv + h / 2f - 0.5f).roundToInt()
            if (ry in 0 until h) {
                var x = 0
                while (x < w) {
                    val rx = ((x - ox + 0.5f - w / 2f) * inv + w / 2f - 0.5f).roundToInt()
                    if (rx in 0 until w) {
                        // Centred on mid-grey to keep float sums accurate.
                        val a = ref.data[ry * w + rx] - 128f
                        val b = cur.data[y * w + x] - 128f
                        n++; sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b
                    }
                    x += stride
                }
            }
            y += stride
        }
        val overlap = n * stride * stride / (w * h).toFloat()
        if (overlap < MIN_OVERLAP) return -1f
        val va = saa - sa * sa / n
        val vb = sbb - sb * sb / n
        // Flat, textureless areas match anything: refuse them.
        if (va / n < 4f || vb / n < 4f) return -1f
        val zncc = (sab - sa * sb / n) / sqrt(max(1e-6f, va * vb))
        // Small overlaps correlate by chance; trust them a little less.
        return zncc * (0.9f + 0.1f * overlap.coerceAtMost(1f)) - 0.0001f * (abs(ox) + abs(oy))
    }

    private companion object {
        const val FACTOR = 4
        const val MAX_SHIFT = 0.55f
        const val MIN_OVERLAP = 0.25f
        const val MIN_CONFIDENCE = 0.68f

        /** Local search window (coarse cells) while tracking is going well. */
        const val NEAR = 6
    }
}
