package org.shellcam.app

import android.content.Intent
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
fun EditScreen(photo: Photo, store: PhotoStore, complete: suspend (Photo, Recipe) -> Recipe, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recipe by remember(photo) { mutableStateOf(store.recipe(photo)) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val source by produceState<android.graphics.Bitmap?>(null, photo) {
        value = withContext(Dispatchers.IO) { runCatching { store.load(photo, 1280) }.getOrNull() }
    }
    val image by produceState<ImageBitmap?>(null, source, recipe) {
        val s = source ?: return@produceState
        value = withContext(Dispatchers.Default) { Developer.develop(s, recipe, photo.takenAt).asImageBitmap() }
    }

    // AI grading picked now, or on a photo it has never seen.
    LaunchedEffect(photo, recipe.look) {
        val full = runCatching { complete(photo, recipe) }.getOrNull() ?: return@LaunchedEffect
        if (full.mood != recipe.mood) { recipe = recipe.copy(mood = full.mood); store.setRecipe(photo, recipe) }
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

    EditLayout(image, recipe, busy, onChange = { recipe = it; store.setRecipe(photo, it) }, onClose = onClose,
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
    onClose: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit, onSave: () -> Unit,
) = Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(R.drawable.ic_back, R.string.back, active = false, onClick = onClose)
        Spacer(Modifier.weight(1f))
        IconBtn(R.drawable.ic_trash, R.string.delete, active = false) { if (!busy) onDelete() }
        IconBtn(R.drawable.ic_share, R.string.share, active = false) { if (!busy) onShare() }
        Button(onSave, enabled = !busy) { Text(stringResource(R.string.save_copy)) }
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
        if (image != null) Image(image, stringResource(R.string.photo), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else CircularProgressIndicator()
    }
    LookPicker(recipe, onChange = onChange)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { FrameOptions(recipe, onChange) }
}
