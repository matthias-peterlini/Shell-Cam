package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.shellcam.core.Mask
import org.shellcam.core.RgbFrame
import org.shellcam.core.SubjectTensor
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.system.measureTimeMillis

/** A salient-object model (image in, probability map out) in LiteRT/TFLite format. Single-thread use. */
class SubjectModel(file: File) : Closeable {
    private val interpreter: Interpreter
    private val channelsFirst: Boolean
    private val width: Int
    private val height: Int
    private val maps: List<Int>

    init {
        val data = FileInputStream(file).use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()) }
        interpreter = Interpreter(data, Interpreter.Options().setNumThreads(4))
        try {
            require(interpreter.inputTensorCount == 1) { "one input expected" }
            val input = interpreter.getInputTensor(0)
            val s = input.shape()
            require(input.dataType() == DataType.FLOAT32 && s.size == 4 && s[0] == 1 && (s[1] == 3 || s[3] == 3)) { "image input expected" }
            channelsFirst = s[1] == 3
            height = if (channelsFirst) s[2] else s[1]
            width = if (channelsFirst) s[3] else s[2]
            require(width in 64..1024 && height in 64..1024) { "unsupported size" }
            maps = (0 until interpreter.outputTensorCount).filter {
                val t = interpreter.getOutputTensor(it)
                t.dataType() == DataType.FLOAT32 && t.numElements() == width * height
            }
            require(maps.isNotEmpty()) { "no map of the subject among the outputs" }
        } catch (e: Throwable) {
            interpreter.close()
            throw e
        }
    }

    fun find(image: Bitmap): Mask {
        val small = Bitmap.createScaledBitmap(image, width, height, true)
        val px = IntArray(width * height)
        small.getPixels(px, 0, width, 0, 0, width, height)
        val input = floats(px.size * 3).apply { asFloatBuffer().put(SubjectTensor.encode(RgbFrame(width, height, px), channelsFirst)) }
        val outputs = maps.associateWith { floats(px.size) }
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)
        return SubjectTensor.decode(outputs.values.map { b -> b.rewind(); FloatArray(px.size).also { b.asFloatBuffer().get(it) } }, width, height)
    }

    override fun close() = interpreter.close()

    private fun floats(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
}

data class InstalledModel(val name: String, val bytes: Long, val millis: Long)

/** Models known to work, downloaded by the browser because Shell Cam itself never goes online. */
enum class SuggestedModel(val title: Int, val detail: Int, val url: String) {
    SMALL(R.string.model_small, R.string.model_small_detail,
        "https://huggingface.co/wasi-master/u2netp-tflite/resolve/18fce8c31c4f0ed5a2ee26ebcae388623a9c70e4/u2netp.tflite?download=true"),
    FULL(R.string.model_full, R.string.model_full_detail,
        "https://huggingface.co/litert-community/U-2-Net/resolve/e013d8880949f9739ae81f63464cde9dbe36c874/u2net_fp16.tflite?download=true"),
}

/** The optional model the user installed from a file. */
class ModelStore(context: Context, private val open: (File) -> SubjectModel = ::SubjectModel) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("model", Context.MODE_PRIVATE)
    private val dir = File(app.filesDir, "models").apply { mkdirs() }

    /** Every install gets a new file name, so a model in use is never overwritten. */
    private fun current() = prefs.getString("file", null)?.let { File(dir, it) }?.takeIf { it.exists() }

    @Volatile var file: File? = current(); private set
    var installed by mutableStateOf(info()); private set
    var busy by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set

    private fun info() = file?.let { InstalledModel(prefs.getString("name", null) ?: it.name, it.length(), prefs.getLong("millis", 0)) }

    /** Copies the file, proves it works on this phone, and only then replaces the previous model. */
    suspend fun install(uri: Uri) {
        if (busy) return
        busy = true
        failed = false
        try {
            withContext(Dispatchers.IO) {
                val fresh = File(dir, "${System.currentTimeMillis()}.tflite")
                try {
                    copy(uri, fresh)
                    val millis = open(fresh).use { model ->
                        val test = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888)
                        model.find(test) // the first run includes warm-up
                        measureTimeMillis { model.find(test) }
                    }
                    prefs.edit().putString("file", fresh.name).putString("name", nameOf(uri)).putLong("millis", millis).commit()
                } catch (e: Throwable) {
                    fresh.delete()
                    throw e
                }
                file = fresh
                clean()
            }
            installed = info()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ShellCam", "model rejected", e)
            failed = true
        } catch (e: LinkageError) {
            Log.w("ShellCam", "model runtime unavailable", e)
            failed = true
        } finally {
            busy = false
        }
    }

    fun remove() {
        if (busy) return
        file = null
        prefs.edit().clear().apply()
        clean()
        installed = null
        failed = false
    }

    private fun clean() { dir.listFiles()?.forEach { if (it != file) it.delete() } }

    private fun copy(uri: Uri, to: File) {
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("unreadable file")
        input.use { from ->
            to.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("file too large")
                    out.write(buffer, 0, n)
                    // Fail early on photos, archives and web pages: models carry "TFL3" at byte 4.
                    if (total == n.toLong() && (n < 8 || String(buffer, 4, 4, Charsets.US_ASCII) != "TFL3")) throw IOException("not a model")
                }
                if (total == 0L) throw IOException("empty file")
            }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "model.tflite"

    private companion object { const val MAX_BYTES = 300L shl 20 }
}
