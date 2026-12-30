package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.*
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.*
import org.shellcam.core.*
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

/** What the coach is doing; drives the overlay. */
sealed interface Coach {
    data object Idle : Coach
    /** @property at the subject the user touched, in viewfinder coordinates, if any. */
    data class Scanning(val at: PointF? = null) : Coach
    data class Aiming(val target: Box, val direction: Direction, val hold: Float, val reason: Reason) : Coach
    data object Locked : Coach
    data class Problem(val message: Int) : Coach
}

/** Where this box ends up when the picture grows [k] times around its centre. */
private fun Box.zoomed(k: Float) = Box(0.5f + (left - 0.5f) * k, 0.5f + (top - 0.5f) * k, 0.5f + (right - 0.5f) * k, 0.5f + (bottom - 0.5f) * k)

/** Owns the camera and the coaching loop. Call from the main thread. */
class CameraEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: PhotoStore,
    private val settings: Settings,
    models: ModelStore,
) {
    val view = PreviewView(context).apply {
        // TextureView, so that looks can be applied live as a layer colour filter.
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FIT_CENTER
    }

    var coach by mutableStateOf<Coach>(Coach.Idle); private set
    var front by mutableStateOf(false); private set
    var flash by mutableStateOf(false); private set
    var hasFlash by mutableStateOf(false); private set
    var zoom by mutableFloatStateOf(1f); private set
    var minZoom by mutableFloatStateOf(1f); private set
    var maxZoom by mutableFloatStateOf(1f); private set
    var lastPhoto by mutableStateOf(store.list().firstOrNull()); private set
    /** Photos taken so far in the running series, or null. */
    var seriesProgress by mutableStateOf<Int?>(null); private set
    var error by mutableStateOf<Int?>(null)
    var shots by mutableStateOf<List<Shot>>(emptyList()); private set
    /** What is in the current idea, in words, when the coach is sure enough. */
    var description by mutableStateOf<String?>(null); private set

    private val analysisThread = Executors.newSingleThreadExecutor()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val exports = Dispatchers.IO.limitedParallelism(1)
    private val reader = SceneReader(context, models)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val describing = Dispatchers.Default.limitedParallelism(1)
    /** Live preview of AI grading: what it recognised and the colour matrix closest to the grade. */
    class Tone(val mood: Mood, val matrix: FloatArray)
    var tone by mutableStateOf<Tone?>(null); private set
    @Volatile private var toneDue = 0L
    private val lazyDescriber = lazy { SceneDescriber(context) }
    private val describer by lazyDescriber
    private var descriptions = emptyMap<Shot, String>()
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var shotIndex = 0
    private var reference: LumaFrame? = null

    /** Zoom chosen by the user: scans happen there, and the coach goes back to it. */
    private var baseZoom = 1f
    private var coachZoomed = false
    private var gliding: Job? = null
    /** Where a gradual zoom is heading, while it runs. */
    private var zoomGoal: Float? = null
    /** A photo just taken, waiting to be shown. */
    var taken by mutableStateOf<Photo?>(null); private set
    private var shooting: Job? = null
    private var binding: Job? = null

    // Written on the main thread, read on the analysis thread.
    private class Round(val id: Int, val session: AimSession?, val tap: PointF? = null, val notBefore: Long = 0, val closer: Boolean = false)
    @Volatile private var round: Round? = null
    private var roundId = 0

    /** The UI is locked to portrait, but photos must be upright however the phone is held. */
    private val orientation = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN) return
            val r = when (degrees) {
                in 60..120 -> Surface.ROTATION_270
                in 150..210 -> Surface.ROTATION_180
                in 240..300 -> Surface.ROTATION_90
                in 0..30, in 330..359 -> Surface.ROTATION_0
                else -> return // between two positions: keep the current one
            }
            if (capture?.targetRotation != r) capture?.targetRotation = r
        }
    }

    init {
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = orientation.enable()
            override fun onViewDetachedFromWindow(v: View) = orientation.disable()
        })
    }

    fun bind(owner: LifecycleOwner) {
        binding?.cancel()
        binding = scope.launch {
            try {
                val provider = ProcessCameraProvider.awaitInstance(context)
                if (!provider.hasCamera(selector())) front = !front
                val fourThirds = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                val preview = Preview.Builder().setResolutionSelector(fourThirds.build()).build()
                val still = ImageCapture.Builder().setResolutionSelector(fourThirds.build())
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF).build()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build())
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setOutputImageRotationEnabled(true)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(analysisThread, ::analyse)
                provider.unbindAll()
                // A shared 3:4 view port makes preview, analysis and photo show exactly the same area.
                val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(still).addUseCase(analysis)
                    .setViewPort(ViewPort.Builder(android.util.Rational(3, 4), Surface.ROTATION_0).build()).build()
                val cam = provider.bindToLifecycle(owner, selector(), group)
                preview.surfaceProvider = view.surfaceProvider
                camera = cam
                capture = still
                hasFlash = cam.cameraInfo.hasFlashUnit()
                cam.cameraInfo.zoomState.removeObservers(owner)
                cam.cameraInfo.zoomState.observe(owner) {
                    zoom = it.zoomRatio; minZoom = it.minZoomRatio; maxZoom = it.maxZoomRatio
                }
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "camera failed", e)
                error = R.string.camera_error
            }
        }
    }

    private fun selector() = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    fun flip(owner: LifecycleOwner) {
        coachZoomed = false
        stopGlide()
        stopCoach()
        stopSeries()
        front = !front
        bind(owner)
    }

    fun toggleFlash() {
        flash = !flash
        capture?.flashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
    }

    /** User-driven zoom: the scanned scene no longer matches, so coaching stops. */
    fun zoomTo(ratio: Float, smooth: Boolean = false) {
        coachZoomed = false
        stopCoach()
        if (smooth) glideZoom(ratio) else { stopGlide(); applyZoom(ratio) }
    }

    private fun applyZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(minZoom, maxZoom))
    }

    /** The zoom to reason about: the destination, while on the way. */
    private val zoomNow get() = zoomGoal ?: zoom

    private fun stopGlide() {
        gliding?.cancel()
        zoomGoal = null
    }

    /**
     * Zooms gradually. [onStep] receives how much the picture has grown so far.
     * Returns how long the movement takes, in milliseconds.
     */
    private fun glideZoom(ratio: Float, onStep: (Float) -> Unit = {}): Long {
        stopGlide()
        val from = zoom
        val to = ratio.coerceIn(minZoom, maxZoom)
        val duration = Glide.duration(from, to)
        if (duration == 0L) { applyZoom(to); return 0 }
        zoomGoal = to
        gliding = scope.launch {
            val start = SystemClock.elapsedRealtime()
            do {
                delay(FRAME)
                val t = (SystemClock.elapsedRealtime() - start) / duration.toFloat()
                val now = Glide.at(from, to, t)
                applyZoom(now)
                onStep(now / from)
            } while (t < 1)
            zoomGoal = null
        }
        return duration
    }

    fun focus(x: Float, y: Float) {
        val point = view.meteringPointFactory.createPoint(x, y)
        camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(point).setAutoCancelDuration(4, TimeUnit.SECONDS).build(),
        )
    }

    // --- Coach ---

    /** A touch on the viewfinder (pixels): focus there and, if wanted, compose around that subject. */
    fun touch(x: Float, y: Float) {
        focus(x, y)
        if (settings.tapSubject && seriesProgress == null && view.width > 0 && view.height > 0)
            scan(PointF((x / view.width).coerceIn(0f, 1f), (y / view.height).coerceIn(0f, 1f)))
    }

    fun scan(at: PointF? = null) {
        if (camera == null || coach is Coach.Scanning) return
        // After a lock we are zoomed in on the previous idea: go back out to see the scene,
        // unless the user is pointing at something in the picture as it is now.
        val settle = if (at == null) backToBase() else 0L
        coachZoomed = false
        baseZoom = if (settle > 0) baseZoom else zoomNow
        shots = emptyList()
        description = null
        coach = Coach.Scanning(at)
        val id = ++roundId
        round = null
        scope.launch {
            delay(settle)
            if (id == roundId) round = Round(id, null, at?.let { if (front) PointF(1 - it.x, it.y) else it })
        }
    }

    /** Undoes the coach's own zoom. Returns how long the picture needs to settle, in milliseconds. */
    private fun backToBase(): Long {
        if (!coachZoomed) return 0
        coachZoomed = false
        return glideZoom(baseZoom) + SETTLE
    }

    fun nextIdea() {
        val ref = reference ?: return
        if (shots.size < 2) return
        shotIndex = (shotIndex + 1) % shots.size
        startAiming(ref, backToBase())
    }

    fun stopCoach() {
        roundId++
        round = null
        shots = emptyList()
        description = null
        // Interrupted half way to a close-up. A finished one keeps its zoom, for more photos.
        if (coach is Coach.Aiming) backToBase()
        coach = Coach.Idle
    }

    private fun startAiming(ref: LumaFrame, settle: Long = 0) {
        val shot = shots[shotIndex]
        description = descriptions[shot]
        coach = Coach.Aiming(display(shot.box), Direction.HOLD, 0f, shot.reason)
        round = Round(++roundId, AimSession(ref, shot), notBefore = SystemClock.elapsedRealtime() + settle)
    }

    /** Runs beside the aiming, so that words never delay the picture. */
    private fun describe(frame: Bitmap, reading: Reading) {
        descriptions = emptyMap()
        if (!settings.describe) return
        scope.launch {
            val found = withContext(describing) {
                try {
                    describer.describe(frame, reading.shots, reading.faces)
                } catch (e: Exception) {
                    Log.w(TAG, "no description", e); emptyMap()
                } catch (e: LinkageError) {
                    Log.w(TAG, "no description", e); emptyMap()
                }
            }
            if (shots !== reading.shots) return@launch // another scan has started
            descriptions = found
            description = found[shots[shotIndex]]
        }
    }

    /** Selfie previews are mirrored; analysis frames are not. */
    private fun display(b: Box) = if (front) b.mirrored() else b

    private fun analyse(image: ImageProxy) {
        val r = round
        try {
            if (r == null) {
                previewTone(image)
                return
            }
            if (r.session == null) {
                if (round === r) round = null
                val bitmap = image.upright()
                val luma = bitmap.luma()
                // Beyond 10x phones mostly enlarge pixels.
                val headroom = (min(maxZoom, 10f) / zoomNow).coerceIn(1f, 6f)
                val found = reader.read(bitmap, headroom, r.tap)
                scope.launch {
                    if (r.id != roundId) return@launch
                    if (found.shots.isEmpty()) { coach = Coach.Problem(R.string.no_scan); return@launch }
                    reference = luma
                    shots = found.shots
                    shotIndex = 0
                    describe(bitmap, found)
                    startAiming(luma)
                }
            } else if (SystemClock.elapsedRealtime() >= r.notBefore) {
                val bitmap = image.upright()
                val state = r.session.update(bitmap.luma(), SystemClock.elapsedRealtime())
                val step = if (state is AimState.Locked && !r.closer) Approach.plan(state.target) else null
                if (step == null) scope.launch { if (r.id == roundId) onAim(r.session, state) }
                else {
                    // What the closer view will look like, cut from this frame: the new reference.
                    if (round === r) round = null
                    val near = bitmap.center(1 / step.factor).luma()
                    scope.launch { if (r.id == roundId) approach(step, near, r.session.shot) }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "analysis failed", e)
            if (r != null) scope.launch {
                if (r.id == roundId) { stopCoach(); coach = Coach.Problem(R.string.no_scan) }
            }
        } finally {
            image.close()
        }
    }

    /** Every couple of seconds is plenty, and spares the battery. */
    private fun previewTone(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (settings.recipe.look != Look.AI || now < toneDue) return
        val picture = image.upright()
        toneDue = Long.MAX_VALUE // until this one is done
        scope.launch {
            try {
                val mood = moodOf(picture)
                tone = withContext(Dispatchers.Default) {
                    val frame = Developer.analysed(picture)
                    Tone(mood, Grade.of(frame, mood, 1f).matrix(frame))
                }
            } finally {
                toneDue = SystemClock.elapsedRealtime() + 2000
            }
        }
    }

    private suspend fun moodOf(picture: Bitmap): Mood = withContext(describing) {
        try {
            describer.mood(picture)
        } catch (e: Exception) {
            Log.w(TAG, "mood unknown", e); Mood.NEUTRAL
        } catch (e: LinkageError) {
            Log.w(TAG, "mood unknown", e); Mood.NEUTRAL
        }
    }

    /** The recipe with everything AI grading needs to know about [photo]. */
    suspend fun complete(photo: Photo, recipe: Recipe): Recipe {
        if (recipe.look != Look.AI || recipe.mood != null) return recipe
        return recipe.copy(mood = moodOf(withContext(Dispatchers.IO) { store.load(photo, 512) }))
    }

    /** Half way: zoom in, then let the user refine the aim in the closer view. */
    private fun approach(step: Approach, near: LumaFrame, shot: Shot) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        coachZoomed = true
        // The frame on screen grows with the picture, from where the far one was to the closer one.
        val start = display(step.box).zoomed(1 / step.factor)
        coach = Coach.Aiming(start, Direction.HOLD, 0f, shot.reason)
        val id = ++roundId
        val duration = glideZoom(zoomNow * step.factor) { grown ->
            if (id == roundId) coach = Coach.Aiming(start.zoomed(min(grown, step.factor)), Direction.HOLD, 0f, shot.reason)
        }
        round = Round(id, AimSession(near, shot.copy(box = step.box)),
            notBefore = SystemClock.elapsedRealtime() + duration + SETTLE, closer = true)
    }

    /** Focus and exposure on the subject itself, wherever it sits in the final picture. */
    private fun focusOn(shot: Shot) {
        if (shot.subject == null) return
        val original = shots.getOrNull(shotIndex)?.box ?: return
        val x = ((shot.focusX - original.left) / original.width).coerceIn(0.05f, 0.95f)
        val y = ((shot.focusY - original.top) / original.height).coerceIn(0.05f, 0.95f)
        focus((if (front) 1 - x else x) * view.width, y * view.height)
    }

    private fun onAim(session: AimSession, state: AimState) {
        when (state) {
            is AimState.Aiming -> {
                val box = display(state.target)
                val direction = when {
                    !front -> state.direction
                    state.direction == Direction.LEFT -> Direction.RIGHT
                    state.direction == Direction.RIGHT -> Direction.LEFT
                    else -> state.direction
                }
                coach = Coach.Aiming(box, direction, state.hold, session.shot.reason)
            }
            is AimState.Locked -> {
                val id = ++roundId
                round = null
                coach = Coach.Locked
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                coachZoomed = true
                val duration = glideZoom(zoomNow * state.zoom)
                scope.launch {
                    delay(duration + 250) // the lens must get there before it can focus
                    if (id != roundId) return@launch
                    focusOn(session.shot)
                    if (!settings.autoShoot) return@launch
                    delay(900) // focus and exposure
                    if (id == roundId) shoot()
                }
            }
            AimState.Lost -> { stopCoach(); coach = Coach.Problem(R.string.lost) }
        }
    }

    private fun ImageProxy.upright(): Bitmap {
        val full = toBitmap()
        val c = cropRect
        return if (c.width() == full.width && c.height() == full.height) full
        else Bitmap.createBitmap(full, c.left, c.top, c.width(), c.height())
    }

    private fun Bitmap.center(share: Float): Bitmap {
        val w = (width * share).toInt().coerceIn(16, width)
        val h = (height * share).toInt().coerceIn(16, height)
        return Bitmap.createBitmap(this, (width - w) / 2, (height - h) / 2, w, h)
    }

    private fun Bitmap.luma(): LumaFrame {
        // Shrink by averaging (in halves) to avoid aliasing, which would hurt matching.
        var b = this
        while (b.width >= TRACK_WIDTH * 2) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        b = Bitmap.createScaledBitmap(b, TRACK_WIDTH, TRACK_HEIGHT, true)
        val px = IntArray(TRACK_WIDTH * TRACK_HEIGHT)
        b.getPixels(px, 0, TRACK_WIDTH, 0, 0, TRACK_WIDTH, TRACK_HEIGHT)
        return RgbFrame(TRACK_WIDTH, TRACK_HEIGHT, px).toLuma()
    }

    // --- Photos ---

    /** Takes one photo, or starts/stops a series. */
    fun shoot() {
        if (shooting?.isActive == true) { stopSeries(); return }
        if (capture == null) return
        val mine = ++roundId
        round = null
        shooting = scope.launch {
            val count = settings.seriesCount
            var single: Photo? = null
            var back = 0L
            try {
                for (i in 1..count) {
                    if (count > 1) seriesProgress = i
                    val started = SystemClock.elapsedRealtime()
                    val photo = takeOne()
                    if (count == 1) single = photo
                    if (i < count) delay(settings.seriesInterval * 1000L - (SystemClock.elapsedRealtime() - started))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "capture failed", e)
                error = R.string.save_failed
            } finally {
                seriesProgress = null
                // Back out of the close-up, unless the user has started something else meanwhile.
                if (roundId == mine) {
                    back = backToBase()
                    stopCoach()
                }
            }
            val after = roundId
            // Let the movement be seen, then show the picture.
            if (back > 0) delay(back - SETTLE + LINGER)
            if (roundId == after && after == mine + 1) taken = single
        }
    }

    /** The photo in [taken] has been shown. */
    fun shown() { taken = null }

    private fun stopSeries() {
        // A single photo must be allowed to finish.
        if (seriesProgress != null) shooting?.cancel()
    }

    private suspend fun takeOne(): Photo? {
        val recipe = settings.recipe.copy(mood = null)
        val photo = Photo(capture(capture ?: return null, store.newFile()))
        // Saving must survive the user stopping the series right now.
        withContext(NonCancellable + Dispatchers.IO) { store.setRecipe(photo, recipe) }
        if (recipe.look != Look.AI) lastPhoto = photo
        scope.launch {
            try {
                val full = complete(photo, recipe)
                if (full != recipe) {
                    // Unless it was edited in the meantime.
                    withContext(Dispatchers.IO) { if (store.recipe(photo) == recipe) store.setRecipe(photo, full) }
                    lastPhoto = photo
                }
                withContext(exports) { store.export(photo, full) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "export failed", e)
                error = R.string.save_failed
            }
        }
        return photo
    }

    private suspend fun capture(use: ImageCapture, file: File): File = suspendCancellableCoroutine { cont ->
        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = front }
        use.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).setMetadata(meta).build(), Dispatchers.IO.asExecutor(),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) = cont.resume(file)
                override fun onError(e: ImageCaptureException) { file.delete(); if (cont.isActive) cont.resumeWithException(e) }
            },
        )
    }

    fun refreshLastPhoto() { lastPhoto = store.list().firstOrNull() }

    fun release() {
        stopGlide()
        roundId++
        round = null
        analysisThread.execute { reader.close() }
        // Queued after any description still being worked out.
        describing.asExecutor().execute { if (lazyDescriber.isInitialized()) describer.close() }
        analysisThread.shutdown()
    }

    private companion object {
        const val TAG = "ShellCam"
        /** Time for a zoom change to show up in the frames. */
        const val SETTLE = 600L
        /** One step of a gradual zoom. */
        const val FRAME = 16L
        /** A breath on the wide view before the photo appears. */
        const val LINGER = 150L
        const val TRACK_WIDTH = 96
        const val TRACK_HEIGHT = 128
    }
}
