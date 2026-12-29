package org.shellcam.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The kind of picture, as recognised by [Describer.mood], and the taste that goes with it.
 *
 * @property middle brightness the middle tones are pulled towards
 * @property balance how much of a colour cast to remove: a sunset must stay orange
 * @property punch contrast; [color] vibrance
 * @property shadows and [highlights] the tint (r, g, b) of dark and bright areas
 */
enum class Mood(
    internal val middle: Float, internal val balance: Float, internal val punch: Float, internal val color: Float,
    internal val shadows: FloatArray, internal val highlights: FloatArray,
    internal val warmSat: Float = 1f, internal val greenSat: Float = 1f, internal val blueSat: Float = 1f,
) {
    NEUTRAL(0.46f, 0.6f, 0.22f, 0.16f, tint(-0.008f, 0f, 0.012f), tint(0.012f, 0.004f, -0.010f)),
    PORTRAIT(0.50f, 0.6f, 0.14f, 0.10f, tint(-0.012f, 0.002f, 0.014f), tint(0.018f, 0.006f, -0.012f), greenSat = 0.85f, blueSat = 0.9f),
    FOOD(0.52f, 0.7f, 0.20f, 0.22f, tint(0.010f, 0f, -0.006f), tint(0.018f, 0.008f, -0.014f), warmSat = 1.1f, blueSat = 0.85f),
    NATURE(0.45f, 0.5f, 0.26f, 0.22f, tint(-0.012f, 0.006f, 0.008f), tint(0.018f, 0.010f, -0.016f), greenSat = 0.94f),
    SEA(0.48f, 0.4f, 0.24f, 0.24f, tint(-0.020f, 0.006f, 0.022f), tint(0.016f, 0.006f, -0.008f), blueSat = 1.12f),
    SUNSET(0.42f, 0.0f, 0.24f, 0.24f, tint(0.004f, -0.008f, 0.026f), tint(0.030f, 0.008f, -0.022f), warmSat = 1.12f),
    NIGHT(0.30f, 0.25f, 0.26f, 0.18f, tint(-0.016f, 0.004f, 0.024f), tint(0.020f, 0.006f, -0.012f)),
    CITY(0.45f, 0.6f, 0.30f, 0.12f, tint(-0.022f, 0.006f, 0.022f), tint(0.024f, 0.010f, -0.016f), greenSat = 0.85f),
    SNOW(0.60f, 0.5f, 0.22f, 0.16f, tint(-0.012f, 0f, 0.020f), tint(0.010f, 0.006f, 0f), blueSat = 0.95f);

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.name == id }
    }
}

private fun tint(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

/**
 * A colour grade made for one picture: exposure, contrast and cast are measured on it,
 * the taste comes from its [Mood]. Same picture and mood, same grade.
 */
class Grade private constructor(private val lut: FloatArray) {

    /** Grades packed ARGB pixels in place. */
    fun apply(px: IntArray, count: Int = px.size) {
        for (i in 0 until count) {
            val p = px[i]
            // Position in the cube, 8 fractional bits' worth of precision is plenty.
            val r = (p shr 16 and 255) * STEP; val g = (p shr 8 and 255) * STEP; val b = (p and 255) * STEP
            val ri = min(r.toInt(), N - 2); val gi = min(g.toInt(), N - 2); val bi = min(b.toInt(), N - 2)
            val fr = r - ri; val fg = g - gi; val fb = b - bi
            val o = ((ri * N + gi) * N + bi) * 3
            // Tetrahedral interpolation: four corners instead of eight, and greys stay exact.
            val a: Int; val c: Int; val hi: Float; val mid: Float; val lo: Float
            if (fr >= fg) {
                if (fg >= fb) { a = R; c = R + G; hi = fr; mid = fg; lo = fb }
                else if (fr >= fb) { a = R; c = R + B; hi = fr; mid = fb; lo = fg }
                else { a = B; c = R + B; hi = fb; mid = fr; lo = fg }
            } else {
                if (fb >= fg) { a = B; c = G + B; hi = fb; mid = fg; lo = fr }
                else if (fb >= fr) { a = G; c = G + B; hi = fg; mid = fb; lo = fr }
                else { a = G; c = R + G; hi = fg; mid = fr; lo = fb }
            }
            val w0 = 1 - hi; val w1 = hi - mid; val w2 = mid - lo
            var out = p ushr 24
            for (k in 0..2) {
                val v = lut[o + k] * w0 + lut[o + a + k] * w1 + lut[o + c + k] * w2 + lut[o + R + G + B + k] * lo
                out = out shl 8 or (v + 0.5f).toInt()
            }
            px[i] = out
        }
    }

    /**
     * The colour matrix (Android layout) closest to this grade on the colours of [frame]:
     * a GPU can apply it to the live viewfinder.
     */
    fun matrix(frame: RgbFrame): FloatArray {
        val before = sample(frame, 600)
        val after = before.copyOf().also { apply(it) }
        // Least squares, with a pull towards "no change" for colours the frame does not contain.
        val a = Array(4) { DoubleArray(7) }
        fun add(x: DoubleArray, y: DoubleArray, w: Double) {
            for (i in 0..3) { for (j in 0..3) a[i][j] += w * x[i] * x[j]; for (k in 0..2) a[i][4 + k] += w * x[i] * y[k] }
        }
        fun rgb(p: Int) = DoubleArray(3) { (p shr (16 - 8 * it) and 255) / 255.0 }
        for (i in before.indices) add(rgb(before[i]) + 1.0, rgb(after[i]), 1.0 / before.size)
        for (corner in 0..7) {
            val c = DoubleArray(3) { (corner shr it and 1).toDouble() }
            add(c + 1.0, c, 0.004)
        }
        for (i in 0..3) {
            val pivot = (i..3).maxByOrNull { abs(a[it][i]) }!!
            val t = a[i]; a[i] = a[pivot]; a[pivot] = t
            for (j in 0..3) if (j != i) { val f = a[j][i] / a[i][i]; for (k in i..6) a[j][k] -= f * a[i][k] }
        }
        return FloatArray(20) { n ->
            val row = n / 5
            val col = n % 5
            when {
                row == 3 -> if (col == 3) 1f else 0f
                col == 3 -> 0f
                col == 4 -> (a[3][4 + row] / a[3][3] * 255).toFloat()
                else -> (a[col][4 + row] / a[col][col]).toFloat()
            }
        }
    }

    companion object {
        private const val N = 33
        private const val STEP = (N - 1) / 255f
        private const val B = 3
        private const val G = N * 3
        private const val R = N * N * 3

        /** @param frame the picture, any size: a few thousand pixels are looked at. */
        fun of(frame: RgbFrame, mood: Mood, strength: Float): Grade {
            val s = strength.coerceIn(0f, 1f)
            val px = sample(frame, 4000)
            val luma = FloatArray(px.size) { val p = px[it]; luma((p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f) }.apply { sort() }
            fun at(q: Float) = luma[(q * (luma.size - 1)).toInt()]

            val gains = balance(px, mood.balance)
            // Stretch to full range, but never far: fog should stay fog, and night night.
            val black = min(at(0.01f) * 0.8f, 0.07f)
            val white = max(at(0.99f), 0.82f)
            val scale = min(1f / (white - black), 1.22f)
            val middle = ((at(0.5f) + at(0.25f) + at(0.75f)) / 3 - black).coerceAtLeast(0.02f) * scale
            val gamma = (ln(mood.middle) / ln(middle.coerceIn(0.03f, 0.95f))).pow(0.45f).coerceIn(0.72f, 1.22f)
            // A hard scene needs no more contrast.
            val spread = at(0.9f) - at(0.1f)
            val punch = mood.punch * (1.5f - 1.25f * spread).coerceIn(0.35f, 1.1f)

            val lut = FloatArray(N * N * N * 3)
            val c = FloatArray(3)
            var o = 0
            for (r in 0 until N) for (g in 0 until N) for (b in 0 until N) {
                val r0 = r / (N - 1f); val g0 = g / (N - 1f); val b0 = b / (N - 1f)
                c[0] = tone(r0 * gains[0], black, scale, gamma, punch)
                c[1] = tone(g0 * gains[1], black, scale, gamma, punch)
                c[2] = tone(b0 * gains[2], black, scale, gamma, punch)
                color(c, mood)
                lut[o++] = (r0 + (c[0] - r0) * s).coerceIn(0f, 1f) * 255
                lut[o++] = (g0 + (c[1] - g0) * s).coerceIn(0f, 1f) * 255
                lut[o++] = (b0 + (c[2] - b0) * s).coerceIn(0f, 1f) * 255
            }
            return Grade(lut)
        }

        private fun tone(v: Float, black: Float, scale: Float, gamma: Float, punch: Float): Float {
            var x = max(0f, (v - black) * scale)
            // Roll off instead of clipping: highlights keep their detail.
            if (x > KNEE) x = KNEE + (1 - KNEE) * (1 - 1 / (1 + (x - KNEE) / (1 - KNEE) * 1.6f)) * ROLL
            x = min(x, 1f).pow(gamma)
            val smooth = x * x * (3 - 2 * x)
            return x + (smooth - x) * punch
        }

        /** Vibrance, per-hue saturation and split toning, gentle on skin. */
        private fun color(c: FloatArray, mood: Mood) {
            val top = max(c[0], max(c[1], c[2]))
            val low = min(c[0], min(c[1], c[2]))
            val y = luma(c[0], c[1], c[2])
            val d = top - low
            val sat = if (top > 0f) d / top else 0f
            val hue = when {
                d < 1e-5f -> 0f
                top == c[0] -> (60 * (c[1] - c[2]) / d + 360) % 360
                top == c[1] -> 60 * (c[2] - c[0]) / d + 120
                else -> 60 * (c[0] - c[1]) / d + 240
            }
            val skin = near(hue, 24f, 26f) * bump(sat, 0.38f, 0.32f)
            val family = 1 + (mood.warmSat - 1) * near(hue, 25f, 50f) + (mood.greenSat - 1) * near(hue, 115f, 60f) + (mood.blueSat - 1) * near(hue, 215f, 60f)
            // Dull colours gain the most, vivid ones hardly change.
            val gain = (1 + 1.35f * mood.color * (1 - sat) * (1 - 0.6f * skin)) * (1 + (family - 1) * (1 - 0.7f * skin))
            val dark = (1 - y) * (1 - y) * min(1f, y * 6)
            val light = y * y * min(1f, (1 - y) * 6)
            for (k in 0..2) c[k] = y + (c[k] - y) * gain + (mood.shadows[k] * dark * TINT + mood.highlights[k] * light * TINT) * (1 - 0.5f * skin)
        }

        private fun near(hue: Float, center: Float, width: Float): Float {
            val d = abs(hue - center).let { min(it, 360 - it) }
            return bump(d, 0f, width)
        }

        private fun bump(v: Float, center: Float, width: Float): Float {
            val t = 1 - abs(v - center) / width
            return if (t <= 0) 0f else t * t * (3 - 2 * t)
        }

        /** Channel gains that remove part of a colour cast, judged on the nearly grey areas. */
        private fun balance(px: IntArray, amount: Float): FloatArray {
            var r = 0f; var g = 0f; var b = 0f; var n = 0f
            for (p in px) {
                val pr = (p shr 16 and 255) / 255f; val pg = (p shr 8 and 255) / 255f; val pb = (p and 255) / 255f
                val top = max(pr, max(pg, pb))
                val sat = if (top > 0) (top - min(pr, min(pg, pb))) / top else 1f
                if (top < 0.15f || top > 0.97f || sat > 0.3f) continue
                val w = 1 - sat / 0.3f
                r += pr * w; g += pg * w; b += pb * w; n += w
            }
            // Too little grey to judge: more likely a colourful subject than a cast.
            val trust = amount * (n / px.size / 0.08f).coerceIn(0f, 1f)
            if (trust == 0f) return floatArrayOf(1f, 1f, 1f)
            val y = luma(r, g, b)
            return floatArrayOf(y / r, y / g, y / b).also { for (k in 0..2) it[k] = (1 + (it[k] - 1) * trust).coerceIn(0.88f, 1.14f) }
        }

        private fun sample(f: RgbFrame, count: Int): IntArray {
            val n = min(count, f.pixels.size)
            return IntArray(n) { f.pixels[(it.toLong() * f.pixels.size / n).toInt()] }
        }

        private fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

        private const val TINT = 2.7f
        private const val KNEE = 0.85f
        private const val ROLL = 1.55f
    }
}
