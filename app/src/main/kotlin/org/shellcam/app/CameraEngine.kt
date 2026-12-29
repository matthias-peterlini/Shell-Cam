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

/** What the coach is doing; drives the overlay. */
sealed interface Coach {
    data object Idle : Coach
    /** @property at the subject the user touched, in viewfinder coordinates, if any. */
    data class Scanning(val at: PointF? = null) : Coach
    data class Aiming(val target: Box, val direction: Direction, val hold: Float, val reason: Reason) : Coach
    data object Locked : Coach
    data class Problem(val message: Int) : Coach
}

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

    private val analysisThread = Executors.newSingleThreadExecutor()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val exports = Dispatchers.IO.limitedParallelism(1)
    private val reader = SceneReader(context, models)
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var shotIndex = 0
    private var reference: LumaFrame? = null
    private var shooting: Job? = null
    private var binding: Job? = null

    // Written on the main thread, read on the analysis thread.
    private class Round(val id: Int, val session: AimSession?, val tap: PointF? = null)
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
    fun zoomTo(ratio: Float) {
        stopCoach()
        applyZoom(ratio)
    }

    private fun applyZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(minZoom, maxZoom))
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
        val settle = if (at == null && coach == Coach.Locked && zoom > 1.05f) { applyZoom(1f); 600L } else 0L
        shots = emptyList()
        coach = Coach.Scanning(at)
        val id = ++roundId
        round = null
        scope.launch {
            delay(settle)
            if (id == roundId) round = Round(id, null, at?.let { if (front) PointF(1 - it.x, it.y) else it })
        }
    }

    fun nextIdea() {
        val ref = reference ?: return
        if (shots.size < 2) return
        shotIndex = (shotIndex + 1) % shots.size
        startAiming(ref)
    }

    fun stopCoach() {
        roundId++
        round = null
        shots = emptyList()
        coach = Coach.Idle
    }

    private fun startAiming(ref: LumaFrame) {
        val shot = shots[shotIndex]
        coach = Coach.Aiming(display(shot.box), Direction.HOLD, 0f, shot.reason)
        round = Round(++roundId, AimSession(ref, shot))
    }

    /** Selfie previews are mirrored; analysis frames are not. */
    private fun display(b: Box) = if (front) b.mirrored() else b

    private fun analyse(image: ImageProxy) {
        val r = round
        try {
            if (r == null) return
            if (r.session == null) {
                if (round === r) round = null
                val bitmap = image.upright()
                val luma = bitmap.luma()
                val headroom = (maxZoom / zoom).coerceIn(1f, 4f)
                val found = reader.read(bitmap, headroom, r.tap)
                scope.launch {
                    if (r.id != roundId) return@launch
                    if (found.isEmpty()) { coach = Coach.Problem(R.string.no_scan); return@launch }
                    reference = luma
                    shots = found
                    shotIndex = 0
                    startAiming(luma)
                }
            } else {
                val state = r.session.update(image.upright().luma(), SystemClock.elapsedRealtime())
                scope.launch { if (r.id == roundId) onAim(r.session, state) }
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
                applyZoom(zoom * state.zoom)
                if (settings.autoShoot) scope.launch {
                    delay(700) // let zoom, focus and exposure settle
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
        roundId++
        round = null
        shooting = scope.launch {
            val count = settings.seriesCount
            try {
                for (i in 1..count) {
                    if (count > 1) seriesProgress = i
                    val started = SystemClock.elapsedRealtime()
                    takeOne()
                    if (i < count) delay(settings.seriesInterval * 1000L - (SystemClock.elapsedRealtime() - started))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "capture failed", e)
                error = R.string.save_failed
            } finally {
                seriesProgress = null
                if (coach is Coach.Aiming || coach is Coach.Scanning) stopCoach()
            }
        }
    }

    private fun stopSeries() {
        // A single photo must be allowed to finish.
        if (seriesProgress != null) shooting?.cancel()
    }

    private suspend fun takeOne() {
        val recipe = settings.recipe
        val photo = Photo(capture(capture ?: return, store.newFile()))
        // Saving must survive the user stopping the series right now.
        withContext(NonCancellable + Dispatchers.IO) { store.setRecipe(photo, recipe) }
        lastPhoto = photo
        scope.launch {
            try {
                withContext(exports) { store.export(photo, recipe) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "export failed", e)
                error = R.string.save_failed
            }
        }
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
        roundId++
        round = null
        analysisThread.execute { reader.close() }
        analysisThread.shutdown()
    }

    private companion object {
        const val TAG = "ShellCam"
        const val TRACK_WIDTH = 96
        const val TRACK_HEIGHT = 128
    }
}
