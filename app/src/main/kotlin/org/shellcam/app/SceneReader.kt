package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.facedetector.FaceDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import org.shellcam.core.*

/** Turns one camera frame into framing suggestions, entirely on the device. Single-thread use. */
class SceneReader(context: Context) {
    private val app = context.applicationContext

    // The coach still works on saliency alone if a model cannot run on this phone.
    private val faces by lazy {
        attempt {
            FaceDetector.createFromOptions(app, FaceDetector.FaceDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("blaze_face_short_range.tflite").build())
                .setMinDetectionConfidence(0.5f).build())
        }
    }
    private val objects by lazy {
        attempt {
            ObjectDetector.createFromOptions(app, ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build())
                .setScoreThreshold(0.35f).setMaxResults(10).build())
        }
    }

    fun read(frame: Bitmap, maxZoom: Float): List<Shot> {
        val subjects = ArrayList<Subject>()
        val image = BitmapImageBuilder(frame).build()
        attempt { faces?.detect(image) }?.detections()?.forEach { d ->
            subjects += Subject(d.boundingBox().normalised(frame), SubjectKind.FACE, d.categories().first().score())
        }
        attempt { objects?.detect(image) }?.detections()?.forEach { d ->
            val c = d.categories().first()
            val kind = kindOf(c.categoryName()) ?: return@forEach
            subjects += Subject(d.boundingBox().normalised(frame), kind, c.score())
        }
        val small = Bitmap.createScaledBitmap(frame, SCAN_WIDTH, SCAN_WIDTH * frame.height / frame.width, true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return Composer(maxZoom).compose(RgbFrame(small.width, small.height, pixels), subjects)
    }

    private fun android.graphics.RectF.normalised(b: Bitmap) =
        Box(left / b.width, top / b.height, right / b.width, bottom / b.height).clamped()

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w("ShellCam", "detector unavailable", e); null
    } catch (e: LinkageError) {
        Log.w("ShellCam", "detector unavailable", e); null
    }

    private companion object {
        const val SCAN_WIDTH = 120
        val ANIMALS = setOf("bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe")
        val FOOD = setOf("banana", "apple", "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut",
            "cake", "bowl", "cup", "wine glass")
        /** Furniture and the like: context, hardly ever the subject. */
        val BACKGROUND = setOf("dining table", "bed", "couch", "refrigerator", "oven", "sink", "toilet")

        fun kindOf(label: String?) = when (label) {
            null, in BACKGROUND -> null
            "person" -> SubjectKind.PERSON
            in ANIMALS -> SubjectKind.ANIMAL
            in FOOD -> SubjectKind.FOOD
            else -> SubjectKind.OBJECT
        }
    }
}
