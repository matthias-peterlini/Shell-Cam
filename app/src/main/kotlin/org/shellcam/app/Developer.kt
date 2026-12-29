package org.shellcam.app

import android.graphics.*
import org.shellcam.core.Look
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.random.Random

/** Applies a [Recipe] to a photo. Everything scales with the picture, so previews match the saved file. */
object Developer {
    fun develop(source: Bitmap, recipe: Recipe, takenAt: Long): Bitmap {
        val w = source.width
        val h = source.height
        val unit = min(w, h) / 100f
        val margins = when (recipe.frame) {
            PhotoFrame.NONE -> RectF()
            PhotoFrame.WHITE, PhotoFrame.DARK -> RectF(5 * unit, 5 * unit, 5 * unit, 5 * unit)
            PhotoFrame.INSTANT -> RectF(6 * unit, 6 * unit, 6 * unit, 22 * unit)
        }
        val out = Bitmap.createBitmap(
            (w + margins.left + margins.right).toInt(), (h + margins.top + margins.bottom).toInt(), Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(out)
        canvas.drawColor(if (recipe.frame == PhotoFrame.DARK) 0xFF141416.toInt() else 0xFFFBFAF6.toInt())

        canvas.save()
        canvas.translate(margins.left, margins.top)
        canvas.clipRect(0, 0, w, h)
        canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = filter(recipe) })
        val area = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val vignette = recipe.look.vignette * recipe.strength
        if (vignette > 0) canvas.drawRect(area, Paint().apply {
            shader = RadialGradient(w / 2f, h / 2f, PointF(w / 2f, h / 2f).length(),
                intArrayOf(0, 0, Color.argb((vignette * 255).toInt(), 0, 0, 0)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
        val grain = recipe.look.grain * recipe.strength
        if (grain > 0) canvas.drawRect(area, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                // A grain is about 1/900 of the short side, at any resolution.
                setLocalMatrix(Matrix().apply { val s = maxOf(1f, min(w, h) / 900f); setScale(s, s) })
            }
            xfermode = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            alpha = (grain * 255).toInt()
        })
        if (recipe.stamp && recipe.frame != PhotoFrame.INSTANT) stamp(canvas, w, h, unit, takenAt)
        canvas.restore()

        if (recipe.stamp && recipe.frame == PhotoFrame.INSTANT) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF55524C.toInt(); textSize = 6 * unit; textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            }
            val text = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(Date(takenAt))
            canvas.drawText(text, out.width / 2f, margins.top + h + 13 * unit, paint)
        }
        return out
    }

    fun filter(recipe: Recipe): ColorFilter? =
        if (recipe.look == Look.NATURAL) null else ColorMatrixColorFilter(recipe.look.matrix(recipe.strength))

    /** The orange date of old compact cameras. */
    private fun stamp(canvas: Canvas, w: Int, h: Int, unit: Float, takenAt: Long) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF9A3C.toInt(); textSize = 4.5f * unit; textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(1.2f * unit, 0f, 0f, 0xCCFF5A00.toInt())
        }
        val text = SimpleDateFormat("''yy  M  d", Locale.ROOT).format(Date(takenAt))
        canvas.drawText(text, w - 5 * unit, h - 5 * unit, paint)
    }

    private val noise: Bitmap by lazy {
        val n = 256
        val r = Random(42)
        val px = IntArray(n * n) {
            val v = (127 + (r.nextFloat() + r.nextFloat() - 1) * 127).toInt().coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }
}
