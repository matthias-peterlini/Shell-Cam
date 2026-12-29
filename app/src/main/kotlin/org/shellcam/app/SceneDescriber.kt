package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import org.shellcam.core.Box
import org.shellcam.core.Describer
import org.shellcam.core.Mood
import org.shellcam.core.Shot
import org.shellcam.core.SubjectKind
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

/** Names what is in front of the camera with the image half of TinyCLIP. Single-thread use. */
class SceneDescriber(context: Context) {
    private val italian = context.resources.configuration.locales[0].language == "it"
    private val words = context.assets.open("describer.tsv").bufferedReader().use { it.readLines() }.filter { it.isNotEmpty() }
    private val describer = Describer(words, context.assets.open("describer.bin").use { it.readBytes() }, italian)
    private val eye = context.assets.openFd("describer.tflite").use { fd ->
        FileInputStream(fd.fileDescriptor).use {
            Interpreter(it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength), Interpreter.Options().setNumThreads(4))
        }
    }
    private val size = eye.getInputTensor(0).shape()[1]
    private val length = eye.getOutputTensor(0).numElements()

    /** One description per shot. @param faces boxes of all the faces in the frame. */
    fun describe(frame: Bitmap, shots: List<Shot>, faces: List<Box>): Map<Shot, String> {
        val scene = look(frame)
        val seen = HashMap<Box, FloatArray>()
        val out = LinkedHashMap<Shot, String>()
        for (shot in shots) {
            val s = shot.subject
            val isPeople = s?.kind == SubjectKind.FACE || s?.kind == SubjectKind.PERSON
            val count = if (isPeople) faces.count { s!!.box.contains(it.centerX, it.centerY) && shot.box.contains(it.centerX, it.centerY) } else 0
            val vector = s?.let { seen.getOrPut(it.box) { look(around(frame, it.box)) } }
            describer.describe(vector, scene, s?.kind, count)?.let { out[shot] = it }
        }
        return out
    }

    /** The kind of picture, which decides how AI grading treats it. */
    fun mood(picture: Bitmap): Mood = describer.mood(look(picture))

    fun close() = eye.close()

    /** A square around the subject with a little context. */
    private fun around(b: Bitmap, box: Box): Bitmap {
        val side = min(max(box.width * b.width, box.height * b.height) * 1.2f, min(b.width, b.height).toFloat()).toInt().coerceAtLeast(16)
        val x = (box.centerX * b.width - side / 2f).toInt().coerceIn(0, b.width - side)
        val y = (box.centerY * b.height - side / 2f).toInt().coerceIn(0, b.height - side)
        return Bitmap.createBitmap(b, x, y, side, side)
    }

    private fun look(image: Bitmap): FloatArray {
        val small = Bitmap.createScaledBitmap(image, size, size, true)
        val px = IntArray(size * size)
        small.getPixels(px, 0, size, 0, 0, size, size)
        val input = ByteBuffer.allocateDirect(px.size * 12).order(ByteOrder.nativeOrder())
        for (p in px) for (shift in intArrayOf(16, 8, 0)) input.putFloat((p shr shift and 255) / 255f)
        input.rewind()
        val output = arrayOf(FloatArray(length))
        eye.run(input, output)
        return output[0]
    }
}
