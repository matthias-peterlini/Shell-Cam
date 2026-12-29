package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.components.containers.NormalizedKeypoint
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.facedetector.FaceDetector
import com.google.mediapipe.tasks.vision.interactivesegmenter.InteractiveSegmenter
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import org.shellcam.core.*
import java.io.File
import java.nio.ByteOrder
import kotlin.math.max

/** What the coach found. @property faces boxes of every face, to count people. */
class Reading(val shots: List<Shot>, val faces: List<Box>)

/** Turns one camera frame into framing suggestions, entirely on the device. Single-thread use. */
class SceneReader(context: Context, private val models: ModelStore) {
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

    private val segmenter by lazy {
        attempt {
            InteractiveSegmenter.createFromOptions(app, InteractiveSegmenter.InteractiveSegmenterOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("magic_touch.tflite").build())
                .setOutputConfidenceMasks(true).setOutputCategoryMask(false).build())
        }
    }

    /** The optional model, reloaded whenever the user installs or removes one. */
    private var extra: SubjectModel? = null
    private var extraFile: File? = null

    private fun extra(): SubjectModel? {
        val wanted = models.file
        if (wanted != extraFile) {
            extra?.close()
            extraFile = wanted
            extra = wanted?.let { attempt { SubjectModel(it) } }
        }
        return extra
    }

    /** @param tap the point the user touched on the subject, or null to let the coach choose. */
    fun read(frame: Bitmap, maxZoom: Float, tap: PointF? = null): Reading {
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
        val people = subjects.filter { it.kind == SubjectKind.FACE }.map { it.box }
        val scene = RgbFrame(small.width, small.height, pixels)
        if (tap != null) {
            val chosen = subjectAt(tap.x, tap.y, attempt { segment(image, tap) }, subjects)
            return Reading(Composer(maxZoom).compose(scene, subjects, chosen), people)
        }
        attempt { extra()?.find(frame)?.mainRegion() }?.let { subjects += Subject(it, SubjectKind.SALIENT, 0.9f) }
        return Reading(Composer(maxZoom).compose(scene, subjects), people)
    }

    private fun segment(image: MPImage, tap: PointF): Mask? {
        val point = InteractiveSegmenter.RegionOfInterest.create(NormalizedKeypoint.create(tap.x, tap.y))
        val mask = segmenter?.segment(image, point)?.confidenceMasks()?.orElse(null)?.lastOrNull() ?: return null
        val values = ByteBufferExtractor.extract(mask).order(ByteOrder.nativeOrder()).asFloatBuffer()
        // Full camera resolution is far more than a bounding box needs.
        val step = max(1, mask.width / 160)
        val w = mask.width / step
        val h = mask.height / step
        return Mask(w, h, FloatArray(w * h) { values.get(it / w * step * mask.width + it % w * step) })
    }

    /** Frees the native models; must run on the thread that used them. */
    fun close() {
        extra?.close()
        extra = null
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
