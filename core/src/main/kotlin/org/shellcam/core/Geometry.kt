package org.shellcam.core

import kotlin.math.max
import kotlin.math.min

/** Axis-aligned box in normalised image coordinates (0..1, origin top-left, upright image). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val area get() = max(0f, width) * max(0f, height)

    fun intersectionArea(o: Box): Float =
        max(0f, min(right, o.right) - max(left, o.left)) * max(0f, min(bottom, o.bottom) - max(top, o.top))

    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    fun iou(o: Box): Float {
        val i = intersectionArea(o)
        val u = area + o.area - i
        return if (u <= 0f) 0f else i / u
    }

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

    fun clamped() = Box(left.coerceIn(0f, 1f), top.coerceIn(0f, 1f), right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f))

    /** Mirrors horizontally, e.g. to draw over a selfie preview. */
    fun mirrored() = Box(1 - right, top, 1 - left, bottom)

    companion object {
        val FULL = Box(0f, 0f, 1f, 1f)
        fun centered(cx: Float, cy: Float, size: Float) =
            Box(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
    }
}

enum class SubjectKind { FACE, PERSON, ANIMAL, FOOD, OBJECT, SALIENT }

/** Something worth photographing, found by a detector or by the saliency map. */
data class Subject(val box: Box, val kind: SubjectKind, val confidence: Float)
