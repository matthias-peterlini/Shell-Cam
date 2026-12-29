package org.shellcam.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** An untouched original kept inside the app. */
data class Photo(val file: File) {
    val takenAt get() = file.nameWithoutExtension.toLongOrNull() ?: file.lastModified()
}

/** Originals live in the app; developed copies go to the phone's gallery. */
class PhotoStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "originals").apply { mkdirs() }

    fun newFile(): File {
        var t = System.currentTimeMillis()
        while (File(dir, "$t.jpg").exists()) t++
        return File(dir, "$t.jpg")
    }

    fun list(): List<Photo> = dir.listFiles { f -> f.extension == "jpg" && f.length() > 0 }.orEmpty()
        .map(::Photo).sortedByDescending { it.takenAt }

    fun recipe(p: Photo) = Recipe.decode(sidecar(p).takeIf { it.exists() }?.readText())
    fun setRecipe(p: Photo, r: Recipe) = sidecar(p).writeText(r.encode())
    fun delete(p: Photo) { p.file.delete(); sidecar(p).delete() }
    private fun sidecar(p: Photo) = File(dir, p.file.nameWithoutExtension + ".txt")

    /** Decodes upright, no larger than about [maxSide] pixels on the long side. */
    fun load(p: Photo, maxSide: Int): Bitmap {
        val path = p.file.path
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("unreadable photo")
        val exif = ExifInterface(path)
        val scale = minOf(1f, maxSide / max(raw.width, raw.height).toFloat())
        val m = Matrix().apply {
            postScale(if (exif.isFlipped) -scale else scale, scale)
            postRotate(exif.rotationDegrees.toFloat())
        }
        return if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
    }

    /** Develops at full quality and adds the result to Pictures/ShellCam. */
    fun export(p: Photo, r: Recipe) {
        val name = "ShellCam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date(p.takenAt))
        val temp = File.createTempFile("export", ".jpg", app.cacheDir)
        try {
            render(p, r, temp)
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.DATE_TAKEN, p.takenAt)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ShellCam")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = app.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("gallery refused the photo")
                try {
                    (resolver.openOutputStream(uri) ?: throw IOException("gallery refused the photo"))
                        .use { out -> temp.inputStream().use { it.copyTo(out) } }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            } else {
                @Suppress("DEPRECATION")
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "ShellCam")
                folder.mkdirs()
                var file = File(folder, "$name.jpg")
                var n = 1
                while (file.exists()) file = File(folder, "${name}_${n++}.jpg")
                temp.copyTo(file)
                MediaScannerConnection.scanFile(app, arrayOf(file.path), arrayOf("image/jpeg"), null)
            }
        } finally {
            temp.delete()
        }
    }

    /** A developed copy another app may read. */
    fun shareable(p: Photo, r: Recipe): Uri {
        val folder = File(app.cacheDir, "shared").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val file = File(folder, "ShellCam_${p.takenAt}.jpg")
        render(p, r, file)
        return FileProvider.getUriForFile(app, app.packageName + ".files", file)
    }

    private fun render(p: Photo, r: Recipe, to: File) {
        val source = load(p, MAX_SIDE)
        val out = Developer.develop(source, r, p.takenAt)
        source.recycle()
        val ok = to.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        out.recycle()
        if (!ok) throw IOException("could not encode the photo")
        val from = ExifInterface(p.file.path)
        ExifInterface(to.path).apply {
            for (tag in TAGS) from.getAttribute(tag)?.let { setAttribute(tag, it) }
            setAttribute(ExifInterface.TAG_SOFTWARE, "Shell Cam")
            saveAttributes()
        }
    }

    private companion object {
        const val MAX_SIDE = 4096
        val TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH,
        )
    }
}
