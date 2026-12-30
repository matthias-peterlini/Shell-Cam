package org.shellcam.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.text.format.Formatter
import android.view.View
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.shellcam.core.Box as Region
import org.shellcam.core.Direction
import org.shellcam.core.Look
import org.shellcam.core.Mood
import org.shellcam.core.Reason
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

@Composable
fun CameraScreen(engine: CameraEngine, settings: Settings, models: ModelStore, onFlip: () -> Unit, onGallery: () -> Unit) {
    var showSettings by remember { mutableStateOf(false) }
    val recipe = settings.recipe
    // AI grading follows the scene: glide from one grade to the next instead of jumping.
    val shown = remember { arrayOf(Look.NATURAL.matrix(1f)) }
    LaunchedEffect(recipe, engine.tone) {
        fun show(m: FloatArray) {
            shown[0] = m
            engine.view.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        }
        val plain = Look.NATURAL.matrix(1f)
        when (recipe.look) {
            Look.NATURAL -> { shown[0] = plain; engine.view.setLayerType(View.LAYER_TYPE_NONE, null) }
            Look.AI -> {
                val from = shown[0]
                val full = engine.tone?.matrix ?: plain
                val to = FloatArray(20) { plain[it] + (full[it] - plain[it]) * recipe.strength }
                for (step in 1..12) {
                    show(FloatArray(20) { from[it] + (to[it] - from[it]) * step / 12 })
                    delay(33)
                }
            }
            else -> show(recipe.look.matrix(recipe.strength))
        }
    }
    LaunchedEffect(engine.error) { if (engine.error == R.string.save_failed) { delay(4000); engine.error = null } }

    CameraLayout(
        coach = engine.coach, description = engine.description, ideas = engine.shots.size, error = engine.error, series = engine.seriesProgress,
        flash = engine.flash.takeIf { engine.hasFlash }, zoom = engine.zoom, zoomRange = engine.minZoom..engine.maxZoom,
        settings = settings, mood = engine.tone?.mood,
        viewfinder = {
            AndroidView({ (engine.view.parent as? android.view.ViewGroup)?.removeView(engine.view); engine.view }, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onLongPress = { engine.focus(it.x, it.y) }) { engine.touch(it.x, it.y) } }
                .pointerInput(Unit) { detectTransformGestures { _, _, z, _ -> if (z != 1f) engine.zoomTo(engine.zoom * z) } })
        },
        thumbnail = { Thumbnail(engine.lastPhoto) },
        onCoach = { engine.scan() }, onCancel = engine::stopCoach, onNext = engine::nextIdea, onShoot = engine::shoot,
        onFlip = onFlip, onFlash = engine::toggleFlash, onZoom = { engine.zoomTo(it, smooth = true) }, onGallery = onGallery,
        onSettings = { showSettings = true },
    )
    if (showSettings) SettingsSheet(settings, models) { showSettings = false }
}

/** Everything but the hardware, so it can be rendered in tests. */
@Composable
fun CameraLayout(
    coach: Coach, description: String?, ideas: Int, error: Int?, series: Int?, flash: Boolean?, zoom: Float, zoomRange: ClosedFloatingPointRange<Float>,
    settings: Settings, mood: Mood? = null, viewfinder: @Composable BoxScope.() -> Unit, thumbnail: @Composable () -> Unit,
    onCoach: () -> Unit, onCancel: () -> Unit, onNext: () -> Unit, onShoot: () -> Unit, onFlip: () -> Unit, onFlash: () -> Unit,
    onZoom: (Float) -> Unit, onGallery: () -> Unit, onSettings: () -> Unit,
) {
    var showLooks by remember { mutableStateOf(false) }
    val busy = coach is Coach.Aiming || coach is Coach.Scanning
    Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (flash != null) IconBtn(if (flash) R.drawable.ic_flash else R.drawable.ic_flash_off, R.string.flash, active = flash, onClick = onFlash)
            else Spacer(Modifier.size(48.dp))
            IconBtn(R.drawable.ic_looks, R.string.looks, active = showLooks || settings.recipe.look != Look.NATURAL) { showLooks = !showLooks }
            IconBtn(R.drawable.ic_tune, R.string.settings, active = false, onClick = onSettings)
        }

        Box(Modifier.weight(1f).wrapContentSize().aspectRatio(3 / 4f).clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
            viewfinder()
            if (settings.grid && !busy) GridAndLevel()
            if (coach is Coach.Aiming) TargetOverlay(coach)
            if (coach is Coach.Scanning) ScanOverlay(coach.at)
            Banner(coach, error, series, settings, Modifier.align(Alignment.TopCenter).padding(12.dp))
            Column(Modifier.align(Alignment.BottomCenter).padding(10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                if (description != null) Text(description, Modifier.background(Shell, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 7.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                if (!busy) ZoomStops(zoom, zoomRange, onZoom)
            }
        }

        // Fixed height: the viewfinder must not jump when options appear.
        Column(Modifier.fillMaxWidth().height(196.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f), Alignment.Center) { when {
                busy -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), color = Mist) }
                    if (ideas > 1) TextButton(onClick = onNext) { Text(stringResource(R.string.another)) }
                }
                coach == Coach.Locked && ideas > 1 && !showLooks -> TextButton(onClick = onNext) { Text(stringResource(R.string.another)) }
                showLooks -> LookPicker(settings.recipe, mood) { settings.recipe = it }
            } }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                val gallery = stringResource(R.string.gallery)
                Box(Modifier.size(52.dp).clip(CircleShape).background(Panel).clickable(onClick = onGallery)
                    .semantics { contentDescription = gallery }) { thumbnail() }
                val pearl = stringResource(R.string.coach)
                Pearl(Modifier.size(60.dp).clip(CircleShape).clickable(enabled = coach !is Coach.Scanning, onClick = onCoach)
                    .semantics { contentDescription = pearl })
                Shutter(coach == Coach.Locked, series != null, onShoot)
                IconBtn(R.drawable.ic_flip, R.string.flip, active = false, size = 52, onClick = onFlip)
            }
        }
    }
}

@Composable
private fun Shutter(ready: Boolean, running: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.shutter)
    val color = if (ready || running) Shell else Foam
    Box(Modifier.size(76.dp).border(3.dp, color, CircleShape).padding(7.dp).clip(CircleShape)
        .clickable(onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        if (running) Box(Modifier.size(26.dp).background(color, RoundedCornerShape(6.dp)))
        else Box(Modifier.fillMaxSize().background(color, CircleShape))
    }
}

@Composable
fun IconBtn(icon: Int, label: Int, active: Boolean, modifier: Modifier = Modifier, size: Int = 48, onClick: () -> Unit) {
    IconButton(onClick, modifier.size(size.dp)) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(24.dp), if (active) Shell else Foam)
    }
}

@Composable
private fun Banner(coach: Coach, error: Int?, series: Int?, settings: Settings, modifier: Modifier) {
    val title: String
    var detail: String? = null
    when {
        error != null -> title = stringResource(error)
        series != null -> title = stringResource(R.string.series_running, series, settings.seriesCount)
        else -> title = stringResource(when (coach) {
            Coach.Idle -> if (settings.tapSubject) R.string.hint_idle_tap else R.string.hint_idle
            is Coach.Scanning -> R.string.scanning
            Coach.Locked -> R.string.locked
            is Coach.Problem -> coach.message
            is Coach.Aiming -> {
                detail = stringResource(coach.reason.text)
                when (coach.direction) {
                    Direction.LEFT -> R.string.move_left
                    Direction.RIGHT -> R.string.move_right
                    Direction.UP -> R.string.move_up
                    Direction.DOWN -> R.string.move_down
                    Direction.HOLD -> R.string.hold
                }
            }
        })
    }
    Column(modifier.background(Color(0xB3101114), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Foam, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        detail?.let { Text(it, color = Shell, fontSize = 13.sp) }
    }
}

private val Reason.text: Int
    get() = when (this) {
        Reason.PORTRAIT -> R.string.reason_portrait
        Reason.GROUP -> R.string.reason_group
        Reason.THIRDS -> R.string.reason_thirds
        Reason.CENTERED -> R.string.reason_centered
        Reason.CLOSER -> R.string.reason_closer
        Reason.CLEANER -> R.string.reason_cleaner
        Reason.WIDE -> R.string.reason_wide
        Reason.DETAIL -> R.string.reason_detail
        Reason.SPACE -> R.string.reason_space
    }

/** The target frame glued to the scene, plus the fixed reticle it has to meet. */
@Composable
private fun TargetOverlay(aim: Coach.Aiming) = Canvas(Modifier.fillMaxSize()) {
    val t: Region = aim.target
    val topLeft = Offset(t.left * size.width, t.top * size.height)
    val box = Size(t.width * size.width, t.height * size.height)
    val outside = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
        addRoundRect(androidx.compose.ui.geometry.RoundRect(androidx.compose.ui.geometry.Rect(topLeft, box), CornerRadius(14.dp.toPx())))
    }
    drawPath(outside, Color.Black.copy(alpha = 0.42f))
    val color = if (aim.direction == Direction.HOLD) Shell else Color.White
    drawRoundRect(color, topLeft, box, CornerRadius(14.dp.toPx()), Stroke(2.5.dp.toPx()))

    // Bring the pearl (target centre) into the ring (screen centre).
    val pearl = Offset(t.centerX * size.width, t.centerY * size.height)
    val ring = 20.dp.toPx()
    if ((pearl - center).getDistance() > ring) drawLine(color.copy(alpha = 0.6f), center, pearl, 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
    drawCircle(Color.White, ring, center, style = Stroke(2.dp.toPx()))
    if (aim.hold > 0) drawArc(Shell, -90f, 360 * aim.hold.coerceAtMost(1f), false,
        center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(5.dp.toPx()))
    drawCircle(color, 8.dp.toPx(), pearl)
}

@Composable
private fun ScanOverlay(at: android.graphics.PointF?) {
    // A still frame under test/inspection: endless animations never go idle.
    val phase = if (LocalInspectionMode.current) 0.5f else {
        val t = rememberInfiniteTransition(label = "scan")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100)), label = "scan").value
    }
    Canvas(Modifier.fillMaxSize()) {
        if (at != null) {
            // The user chose: rings around the finger instead of sweeping the scene.
            val c = Offset(at.x * size.width, at.y * size.height)
            drawCircle(Shell.copy(alpha = 1 - phase), (14 + 46 * phase).dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
            drawCircle(Color.White, 7.dp.toPx(), c)
            return@Canvas
        }
        val y = size.height * phase
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Shell.copy(alpha = 0.35f)), y - 90.dp.toPx(), y),
            Offset(0f, y - 90.dp.toPx()), Size(size.width, 90.dp.toPx()))
    }
}

@Composable
private fun GridAndLevel() {
    val roll by rememberRoll()
    Canvas(Modifier.fillMaxSize()) {
        val line = Color.White.copy(alpha = 0.28f)
        for (i in 1..2) {
            drawLine(line, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1.dp.toPx())
            drawLine(line, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1.dp.toPx())
        }
        roll?.let { level(it) }
    }
}

private fun DrawScope.level(roll: Float) {
    // Relative to the nearest upright or sideways position; hidden when wildly off (nobody is levelling then).
    val off = roll - (roll / 90).roundToInt() * 90
    if (abs(off) > 20) return
    val ok = abs(off) < 1f
    val half = 34.dp.toPx()
    val base = (roll / 90).roundToInt() * -90f
    rotate(base - if (ok) 0f else off) {
        drawLine(if (ok) Shell else Color.White, center - Offset(half, 0f), center + Offset(half, 0f), 2.dp.toPx())
    }
}

/** Device roll in degrees, or null when unknown (no sensor, or phone lying flat). */
@Composable
private fun rememberRoll(): State<Float?> {
    val context = LocalContext.current
    val roll = remember { mutableStateOf<Float?>(null) }
    DisposableEffect(Unit) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val (x, y, z) = e.values
                roll.value = if (abs(z) > 8.5f) null else Math.toDegrees(atan2(-x, y).toDouble()).toFloat()
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        if (sensor != null) manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { manager.unregisterListener(listener) }
    }
    return roll
}

@Composable
private fun ZoomStops(zoom: Float, range: ClosedFloatingPointRange<Float>, onZoom: (Float) -> Unit) {
    val stops = buildList {
        if (range.start < 0.95f) add(range.start)
        for (s in listOf(1f, 2f, 4f, 8f)) if (s in range) add(s)
    }
    if (stops.size < 2) return
    val current = stops.lastOrNull { it <= zoom + 0.02f } ?: stops.first()
    Row(Modifier.background(Color(0x99101114), CircleShape).padding(4.dp)) {
        for (s in stops) {
            val on = s == current
            Box(Modifier.size(width = if (on) 48.dp else 40.dp, height = 40.dp).clip(CircleShape)
                .background(if (on) Color(0x55000000) else Color.Transparent).clickable { onZoom(s) }, Alignment.Center) {
                Text(ratio(if (on) zoom else s) + if (on) "×" else "", color = if (on) Shell else Foam, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun ratio(z: Float) = if (abs(z - z.roundToInt()) < 0.05f) z.roundToInt().toString() else String.format(Locale.getDefault(), "%.1f", z)

/** @param mood what AI grading sees right now. */
@Composable
fun LookPicker(recipe: Recipe, mood: Mood? = recipe.mood, onChange: (Recipe) -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Look.entries) { look ->
            FilterChip(look == recipe.look, { onChange(recipe.copy(look = look)) }, {
                val name = stringResource(look.label)
                Text(if (look == Look.AI && look == recipe.look && mood != null) name + " · " + stringResource(mood.label) else name)
            })
        }
    }
    if (recipe.look != Look.NATURAL) {
        val label = stringResource(R.string.strength)
        Slider(recipe.strength, { onChange(recipe.copy(strength = it)) },
            Modifier.padding(horizontal = 48.dp).height(36.dp).semantics { contentDescription = label }, valueRange = 0.1f..1f)
    }
}

@Composable
private fun Thumbnail(photo: Photo?) {
    val image = rememberDeveloped(photo, 160)
    if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(settings: Settings, models: ModelStore, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) { SettingsContent(settings, models) }
}

@Composable
fun SettingsContent(settings: Settings, models: ModelStore) = Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp), Arrangement.spacedBy(14.dp)) {
    SwitchRow(R.string.tap_subject, settings.tapSubject) { settings.tapSubject = it }
    SwitchRow(R.string.describe, settings.describe) { settings.describe = it }
    SwitchRow(R.string.auto_shoot, settings.autoShoot) { settings.autoShoot = it }
    SwitchRow(R.string.grid, settings.grid) { settings.grid = it }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(stringResource(R.string.series))
        val n = settings.seriesCount
        Text(if (n == 1) stringResource(R.string.series_off)
        else stringResource(R.string.series_count, n) + " · " + stringResource(R.string.series_interval, settings.seriesInterval), color = Shell)
    }
    Slider(settings.seriesCount.toFloat(), { settings.seriesCount = it.roundToInt() }, valueRange = 1f..20f, steps = 18)
    if (settings.seriesCount > 1)
        Slider(settings.seriesInterval.toFloat(), { settings.seriesInterval = it.roundToInt() }, valueRange = 1f..10f, steps = 8)
    HorizontalDivider()
    FrameOptions(settings.recipe) { settings.recipe = it }
    HorizontalDivider()
    ModelSection(models)
}

/** Optional subject model: download with the browser, then install from the file. */
@Composable
private fun ModelSection(models: ModelStore) {
    val context = LocalContext.current
    val scope = (LocalLifecycleOwner.current).lifecycleScope
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // Tied to the activity: closing the panel must not interrupt the installation.
        if (uri != null) scope.launch { models.install(uri) }
    }
    val model = models.installed
    Text(stringResource(R.string.model_title), fontWeight = FontWeight.SemiBold)
    if (model == null) Text(stringResource(R.string.model_intro), color = Mist, fontSize = 13.sp)
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(model.name, color = Shell, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.model_active, Formatter.formatShortFileSize(context, model.bytes), model.millis), color = Mist, fontSize = 13.sp)
        }
        TextButton({ models.remove() }, enabled = !models.busy) { Text(stringResource(R.string.model_remove)) }
    }
    if (model == null) for (m in SuggestedModel.entries) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(m.title))
            Text(stringResource(m.detail), color = Mist, fontSize = 13.sp)
        }
        TextButton({
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.url)))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, R.string.no_browser, Toast.LENGTH_LONG).show()
            }
        }) { Text(stringResource(R.string.model_download)) }
    }
    if (models.failed) Text(stringResource(R.string.model_failed), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
    OutlinedButton({ pick.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !models.busy) {
        Text(stringResource(if (models.busy) R.string.model_checking else R.string.model_install))
    }
}

@Composable
fun FrameOptions(recipe: Recipe, onChange: (Recipe) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Text(stringResource(R.string.frame), color = Mist)
    for (f in PhotoFrame.entries) FilterChip(recipe.frame == f, { onChange(recipe.copy(frame = f)) }, { Text(stringResource(f.label)) })
    FilterChip(recipe.stamp, { onChange(recipe.copy(stamp = !recipe.stamp)) }, { Text(stringResource(R.string.date_stamp)) })
}

@Composable
private fun SwitchRow(label: Int, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(on, onChange)
    }
