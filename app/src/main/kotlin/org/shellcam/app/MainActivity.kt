package org.shellcam.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope

class MainActivity : ComponentActivity() {
    private val store by lazy { PhotoStore(this) }
    private val settings by lazy { Settings(this) }
    private val models by lazy { ModelStore(this) }
    private val engine by lazy { CameraEngine(this, lifecycleScope, store, settings, models) }
    private var engineUsed = false
    private var cameraVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ShellTheme { App() } }
    }

    private fun granted() = needed().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun needed() = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()

    @Composable
    private fun App() {
        var allowed by remember { mutableStateOf(granted()) }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = granted() }
        if (!allowed) { Permission { allowed = granted() }; return }

        var inGallery by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf<Photo?>(null) }
        var fresh by remember { mutableStateOf<Photo?>(null) }
        LaunchedEffect(Unit) { engineUsed = true; engine.bind(this@MainActivity) }
        SideEffect { cameraVisible = open == null && !inGallery }

        // A photo just taken opens by itself, unless the user has gone elsewhere.
        LaunchedEffect(engine.taken) {
            val photo = engine.taken ?: return@LaunchedEffect
            if (!inGallery && open == null) { fresh = photo; open = photo }
            engine.shown()
        }
        fun close() { open = null; fresh = null; engine.refreshLastPhoto() }
        BackHandler(enabled = open != null || inGallery) { if (open != null) close() else inGallery = false }

        AnimatedContent(
            targetState = open to inGallery,
            modifier = Modifier.fillMaxSize().background(Ink),
            transitionSpec = { (fadeIn(tween(280)) + scaleIn(tween(280), initialScale = 0.93f)) togetherWith fadeOut(tween(200)) },
            label = "screen",
        ) { (photo, gallery) ->
            when {
                photo != null -> EditScreen(photo, store, engine::complete, fresh = photo == fresh, onClose = ::close)
                gallery -> GalleryScreen(store, onOpen = { open = it }, onClose = { inGallery = false })
                else -> CameraScreen(engine, settings, models, onFlip = { engine.flip(this@MainActivity) }, onGallery = {
                    engine.stopCoach()
                    inGallery = true
                })
            }
        }
    }

    @Composable
    private fun Permission(onResult: () -> Unit) {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            onResult()
            // Android stops showing the dialog after repeated refusals: send the user to the settings page.
            if (result.isNotEmpty() && result.any { !it.value && !shouldShowRequestPermissionRationale(it.key) }) startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
        }
        Column(
            Modifier.fillMaxSize().background(Ink).padding(40.dp),
            Arrangement.spacedBy(28.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.ic_shell), null, Modifier.size(168.dp))
            Text(stringResource(R.string.permission_text), color = Foam, textAlign = TextAlign.Center)
            Button(onClick = { ask.launch(needed()) }) { Text(stringResource(R.string.permission_button)) }
        }
    }

    /** Volume keys work as a shutter, like in every camera app. */
    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP) if (engineUsed && cameraVisible) {
            if (event.repeatCount == 0) engine.shoot()
            return true
        }
        return super.onKeyDown(code, event)
    }

    override fun onDestroy() {
        if (engineUsed) engine.release()
        super.onDestroy()
    }
}
