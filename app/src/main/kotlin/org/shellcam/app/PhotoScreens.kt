package org.shellcam.app

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import org.shellcam.core.Look
import org.shellcam.core.Mood
import kotlin.math.roundToInt
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

/** The photo developed with its own saved recipe, decoded off the main thread. */
@Composable
fun rememberDeveloped(photo: Photo?, side: Int): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, photo) {
        value = photo?.let {
            withContext(Dispatchers.IO) {
                runCatching {
                    val store = PhotoStore(context)
                    Developer.develop(store.load(it, side), store.recipe(it), it.takenAt).asImageBitmap()
                }.getOrNull()
            }
        }
    }.value
}

@Composable
fun GalleryScreen(store: PhotoStore, onOpen: (Photo) -> Unit, onClose: () -> Unit) {
    val photos = remember { store.list() }
    Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_back, R.string.back, active = false, onClick = onClose)
            Text(stringResource(R.string.gallery), color = Foam, fontSize = 20.sp)
        }
        if (photos.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.empty), color = Mist) }
        else LazyVerticalGrid(GridCells.Adaptive(110.dp), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(photos, key = { it.file.name }) { p ->
                Box(Modifier.aspectRatio(3 / 4f).clip(RoundedCornerShape(8.dp)).background(Panel).clickable { onOpen(p) }) {
                    rememberDeveloped(p, 360)?.let {
                        Image(it, stringResource(R.string.photo), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
            }
        }
    }
}

@Composable
fun EditScreen(photo: Photo, store: PhotoStore, complete: suspend (Photo, Recipe) -> Recipe, fresh: Boolean = false, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recipe by remember(photo) { mutableStateOf(store.recipe(photo)) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val source by produceState<android.graphics.Bitmap?>(null, photo) {
        value = withContext(Dispatchers.IO) { runCatching { store.load(photo, 1280) }.getOrNull() }
    }
    val developed by produceState<Pair<Recipe, ImageBitmap>?>(null, source, recipe) {
        val s = source ?: return@produceState
        val r = recipe
        value = r to withContext(Dispatchers.Default) { Developer.develop(s, r, photo.takenAt).asImageBitmap() }
    }
    val image = developed?.second

    // A photo just taken is graded in front of the user: first the bar looks, then it paints.
    var grading by remember(photo) { mutableStateOf(fresh && recipe.look == Look.AI) }
    var revealing by remember(photo) { mutableStateOf(false) }
    val sweep = remember(photo) { Animatable(0f) }
    val graded by rememberUpdatedState(developed?.first?.let { it.look == Look.AI && it.mood != null } == true)
    val before by produceState<ImageBitmap?>(null, source, grading) {
        val s = source
        if (s == null || !grading) return@produceState
        value = withContext(Dispatchers.Default) {
            Developer.develop(s, recipe.copy(look = Look.NATURAL), photo.takenAt).asImageBitmap()
        }
    }
    val started = before != null
    LaunchedEffect(photo, grading, started) {
        if (!grading || !started) return@LaunchedEffect
        do {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(800, easing = LinearEasing))
        } while (!graded)
        revealing = true
        sweep.snapTo(0f)
        sweep.animateTo(1f, tween(1300, easing = FastOutSlowInEasing))
        grading = false
    }

    // AI grading picked now, or on a photo it has never seen.
    LaunchedEffect(photo, recipe.look) {
        val full = runCatching { complete(photo, recipe) }.getOrNull()
        if (full == null) {
            // Unreadable to the model: grade without knowing what it is, and save nothing.
            if (recipe.look == Look.AI && recipe.mood == null) recipe = recipe.copy(mood = Mood.NEUTRAL)
        } else if (full.mood != recipe.mood) { recipe = recipe.copy(mood = full.mood); store.setRecipe(photo, recipe) }
    }

    fun work(block: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ShellCam", "photo action failed", e)
                Toast.makeText(context, R.string.save_failed, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    val reveal = before?.takeIf { grading }?.let { Grading(it, sweep.value, revealing) }
    // Choosing by hand ends the show.
    // Until the untouched picture is ready show nothing: not the grade before the bar paints it.
    EditLayout(image.takeUnless { grading && reveal == null }, recipe, busy || grading, grading = reveal, onChange = { grading = false; recipe = it; store.setRecipe(photo, it) }, onClose = onClose,
        onDelete = { confirmDelete = true },
        onShare = {
            work {
                val uri = withContext(Dispatchers.IO) { store.shareable(photo, recipe) }
                val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = android.content.ClipData.newRawUri(null, uri)
                context.startActivity(Intent.createChooser(send, null))
            }
        },
        onSave = {
            work {
                withContext(Dispatchers.IO) { store.export(photo, recipe) }
                Toast.makeText(context, R.string.saved, Toast.LENGTH_SHORT).show()
            }
        })

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        text = { Text(stringResource(R.string.delete_confirm)) },
        confirmButton = { TextButton({ store.delete(photo); onClose() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun EditLayout(
    image: ImageBitmap?, recipe: Recipe, busy: Boolean, onChange: (Recipe) -> Unit,
    onClose: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit, onSave: () -> Unit, grading: Grading? = null,
) = Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, R.string.back, active = false, onClick = onClose)
        Spacer(Modifier.weight(1f))
        IconBtn(R.drawable.ic_trash, R.string.delete, active = false) { if (!busy) onDelete() }
        IconBtn(R.drawable.ic_share, R.string.share, active = false) { if (!busy) onShare() }
        Button(onSave, enabled = !busy) { Text(stringResource(R.string.save_copy)) }
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
        if (grading != null) GradingView(grading, image, recipe.mood)
        else if (image != null) Image(image, stringResource(R.string.photo), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else CircularProgressIndicator()
    }
    LookPicker(recipe, onChange = onChange)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { FrameOptions(recipe, onChange) }
}

/**
 * The automatic grade while it happens.
 *
 * @property sweep where the bar is, from the top (0) to the bottom (1) of the picture
 * @property revealing the bar is painting the grade; before that it is only looking
 */
class Grading(val before: ImageBitmap, val sweep: Float, val revealing: Boolean)

@Composable
private fun GradingView(grading: Grading, after: ImageBitmap?, mood: Mood?) {
    val before = grading.before
    Box(Modifier.aspectRatio(before.width / before.height.toFloat()), Alignment.TopCenter) {
        val label = stringResource(R.string.photo)
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }) {
            val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val y = size.height * grading.sweep
            drawImage(before, dstSize = whole, filterQuality = FilterQuality.Medium)
            if (grading.revealing && after != null) clipRect(bottom = y) {
                drawImage(after, dstSize = whole, filterQuality = FilterQuality.Medium)
            }
            // The same bar that looks for the shot.
            val band = 90.dp.toPx()
            clipRect {
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Shell.copy(alpha = 0.35f)), y - band, y),
                    Offset(0f, y - band), Size(size.width, band))
                drawLine(Shell, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
            }
        }
        val name = stringResource(R.string.look_ai)
        Text(
            if (grading.revealing && mood != null) name + " · " + stringResource(mood.label) else "$name…",
            Modifier.padding(12.dp).background(Color(0xB3101114), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 9.dp),
            color = Foam, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        )
    }
}
