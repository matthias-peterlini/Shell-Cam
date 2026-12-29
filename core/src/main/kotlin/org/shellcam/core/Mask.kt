package org.shellcam.core

import kotlin.math.max
import kotlin.math.min

/** Per-pixel probability (0..1) of belonging to the subject, as produced by a segmentation model. */
class Mask(val width: Int, val height: Int, val values: FloatArray) {
    init { require(width > 0 && height > 0 && values.size == width * height) }

    /** The main subject, or null when the model is not convinced there is one. */
    fun mainRegion(): Box? = strongestRegion(values, width, height, 0.5f)?.takeIf { it.area in MIN_AREA..0.95f }

    /** The object under a point (a finger is not precise: nearby pixels count too). */
    fun regionAt(x: Float, y: Float): Box? {
        val px = (x * width).toInt().coerceIn(0, width - 1)
        val py = (y * height).toInt().coerceIn(0, height - 1)
        val reach = max(1, (min(width, height) * 0.06f).toInt())
        var seed = -1
        var nearest = Int.MAX_VALUE
        for (yy in max(0, py - reach)..min(height - 1, py + reach)) for (xx in max(0, px - reach)..min(width - 1, px + reach)) {
            val d = (xx - px) * (xx - px) + (yy - py) * (yy - py)
            if (d < nearest && values[yy * width + xx] >= 0.5f) { nearest = d; seed = yy * width + xx }
        }
        if (seed < 0) return null
        return strongestRegion(values, width, height, 0.5f, seed)?.takeIf { it.area >= MIN_AREA }
    }

    private companion object { const val MIN_AREA = 0.0008f }
}

/** What the user pointed at, combining the segmentation under the finger with the detectors. */
fun subjectAt(x: Float, y: Float, mask: Mask?, detected: List<Subject>): Subject {
    val under = detected.filter { it.box.contains(x, y) }.sortedBy { it.box.area }
    under.firstOrNull { it.kind == SubjectKind.FACE }?.let { return it.copy(confidence = 1f) }
    val region = mask?.regionAt(x, y)
    if (region != null) {
        val same = under.filter { it.box.iou(region) > 0.4f }.maxByOrNull { it.box.iou(region) }
        return Subject(region, same?.kind ?: SubjectKind.SALIENT, 1f)
    }
    return under.firstOrNull()?.copy(confidence = 1f)
        ?: Subject(Box.centered(x, y, 0.22f).clamped(), SubjectKind.SALIENT, 1f)
}

/** Box of the connected region with the largest total value above [threshold], or of the one containing [seed]. */
internal fun strongestRegion(values: FloatArray, width: Int, height: Int, threshold: Float, seed: Int? = null): Box? {
    val seen = BooleanArray(values.size)
    val stack = IntArray(values.size)
    var best: Box? = null
    var bestMass = 0f
    for (start in if (seed != null) seed..seed else values.indices) {
        if (seen[start] || !(values[start] >= threshold)) continue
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
    return best
}
