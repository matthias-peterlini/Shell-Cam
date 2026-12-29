package org.shellcam.core

import kotlin.math.max
import kotlin.math.min

/** Small upright colour frame, pixels packed as 0xAARRGGBB. */
class RgbFrame(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(width > 0 && height > 0 && pixels.size == width * height) }

    fun toLuma(): LumaFrame = LumaFrame(width, height, FloatArray(pixels.size) {
        val p = pixels[it]
        0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)
    })
}

class LumaFrame(val width: Int, val height: Int, val data: FloatArray) {
    init { require(width > 0 && height > 0 && data.size == width * height) }

    /** Area-averaging downscale. */
    fun shrink(factor: Int): LumaFrame {
        val w = max(1, width / factor)
        val h = max(1, height / factor)
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            var n = 0
            for (yy in y * factor until min(height, (y + 1) * factor))
                for (xx in x * factor until min(width, (x + 1) * factor)) { sum += data[yy * width + xx]; n++ }
            out[y * w + x] = sum / n
        }
        return LumaFrame(w, h, out)
    }
}

/** Summed-area table: O(1) sums over any rectangle. */
class Integral(val width: Int, val height: Int, src: FloatArray) {
    private val s = DoubleArray((width + 1) * (height + 1))

    init {
        for (y in 0 until height) {
            var row = 0.0
            for (x in 0 until width) {
                row += src[y * width + x]
                s[(y + 1) * (width + 1) + x + 1] = s[y * (width + 1) + x + 1] + row
            }
        }
    }

    /** Sum over [x0,x1) x [y0,y1), clamped to the image. */
    fun sum(x0: Int, y0: Int, x1: Int, y1: Int): Double {
        val l = x0.coerceIn(0, width); val r = x1.coerceIn(l, width)
        val t = y0.coerceIn(0, height); val b = y1.coerceIn(t, height)
        val w = width + 1
        return s[b * w + r] - s[t * w + r] - s[b * w + l] + s[t * w + l]
    }

    fun mean(x0: Int, y0: Int, x1: Int, y1: Int): Double {
        val n = (x1.coerceIn(0, width) - x0.coerceIn(0, width)) * (y1.coerceIn(0, height) - y0.coerceIn(0, height))
        return if (n <= 0) 0.0 else sum(x0, y0, x1, y1) / n
    }

    fun sum(b: Box) = sum(
        Math.round(b.left * width), Math.round(b.top * height),
        Math.round(b.right * width), Math.round(b.bottom * height),
    )
}
