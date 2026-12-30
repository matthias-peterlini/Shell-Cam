package org.shellcam.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.shellcam.core.Direction
import org.shellcam.core.Look
import org.shellcam.core.Reason
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "it-w400dp-h860dp-xhdpi")
class AppTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun scene(w: Int = 900, h: Int = 1200): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h * 0.7f, 0xFF6FA8C9.toInt(), 0xFFF0D9B8.toInt(), Shader.TileMode.CLAMP) })
        c.drawRect(0f, h * 0.7f, w.toFloat(), h.toFloat(), Paint().apply { color = 0xFF3F6B57.toInt() })
        c.drawCircle(w * 0.68f, h * 0.62f, w * 0.1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD94F3D.toInt() })
    }

    private fun screenshot(name: String) {
        val dir = System.getProperty("screenshots") ?: return
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(dir, "$name.png").apply { parentFile?.mkdirs() }.outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun Camera(coach: Coach, settings: Settings, description: String? = null, on: (String) -> Unit = {}) = ShellTheme {
        CameraLayout(coach, description, 3, null, null, false, 1f, 0.6f..8f, settings,
            viewfinder = { Image(scene().asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) },
            thumbnail = {}, onCoach = { on("coach") }, onCancel = { on("cancel") }, onNext = { on("next") }, onShoot = { on("shoot") },
            onFlip = { on("flip") }, onFlash = { on("flash") }, onZoom = { on("zoom$it") }, onGallery = { on("gallery") }, onSettings = { on("settings") })
    }

    private val aiming = Coach.Aiming(org.shellcam.core.Box(0.43f, 0.31f, 0.98f, 0.86f), Direction.RIGHT, 0f, Reason.THIRDS)

    @Test fun idleScreen() {
        val calls = ArrayList<String>()
        compose.setContent { Camera(Coach.Idle, Settings(context), on = { calls += it }) }
        screenshot("idle")
        for (label in listOf("Trova lo scatto migliore", "Scatta", "Cambia fotocamera", "Flash", "Le tue foto", "Impostazioni"))
            compose.onNodeWithContentDescription(label).performClick()
        compose.onNodeWithText("2").performClick()
        assertEquals(listOf("coach", "shoot", "flip", "flash", "gallery", "settings", "zoom2.0"), calls)
    }

    @Test fun aimingScreen() {
        val calls = ArrayList<String>()
        compose.setContent { Camera(aiming, Settings(context), "Boa al mare", on = { calls += it }) }
        screenshot("aiming")
        compose.onNodeWithText("Boa al mare").assertIsDisplayed()
        compose.onNodeWithText("Spostati a destra").assertIsDisplayed()
        compose.onNodeWithText("Un'altra idea").performClick()
        compose.onNodeWithText("Annulla").performClick()
        assertEquals(listOf("next", "cancel"), calls)
    }

    @Test @Config(qualifiers = "en-w360dp-h640dp-xhdpi") fun smallPhoneStillFits() {
        compose.setContent { Camera(Coach.Idle, Settings(context)) }
        compose.onNodeWithContentDescription("Looks").performClick()
        compose.onNodeWithText("Nacre").performClick()
        screenshot("small")
        compose.onNodeWithContentDescription("Take photo").assertIsDisplayed()
        assertEquals(Look.NACRE, Settings(context).recipe.look)
    }

    @Test fun settingsScreen() {
        val s = Settings(context).apply { seriesCount = 5 }
        compose.setContent { ShellTheme { Surface { SettingsContent(s, ModelStore(context)) } } }
        screenshot("settings")
        compose.onNodeWithText("Installa da file").performScrollTo().assertIsEnabled()
        screenshot("settings_model")
        compose.onNodeWithText("Data").performScrollTo().performClick()
        assertTrue(Settings(context).recipe.stamp)
    }

    @Test fun editScreen() {
        val recipe = Recipe(Look.AMBER, 1f, PhotoFrame.INSTANT, true)
        val image = Developer.develop(scene(), recipe, 1_700_000_000_000).asImageBitmap()
        compose.setContent { ShellTheme { Box { EditLayout(image, recipe, false, {}, {}, {}, {}, {}) } } }
        screenshot("edit")
        compose.onNodeWithText("Salva copia").assertIsEnabled()
    }

    @Test fun everyLookAndFrameDevelops() {
        val src = scene(300, 400)
        for (look in Look.entries) for (frame in PhotoFrame.entries) {
            val out = Developer.develop(src, Recipe(look, 1f, frame, true), 0)
            assertEquals(frame == PhotoFrame.NONE, out.width == 300 && out.height == 400)
        }
        val plain = Developer.develop(src, Recipe(), 0)
        assertEquals(src.getPixel(50, 50), plain.getPixel(50, 50))
        val grey = Developer.develop(src, Recipe(Look.PEBBLE, 1f), 0).getPixel(150, 200)
        assertTrue(Math.abs(Color.red(grey) - Color.blue(grey)) <= 2)
    }

    @Test fun recipesSurviveStorageAndGarbage() {
        val r = Recipe(Look.AI, 0.35f, PhotoFrame.DARK, true, org.shellcam.core.Mood.SUNSET)
        assertEquals(r, Recipe.decode(r.encode()))
        for (bad in listOf(null, "", ";;;;", "x;NaN;y;z")) assertEquals(Recipe(), Recipe.decode(bad))
    }

    @Test fun originalIsLoadedUprightAndLeftUntouched() {
        val store = PhotoStore(context)
        val photo = Photo(store.newFile())
        photo.file.outputStream().use { scene(400, 300).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(photo.file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString()); saveAttributes()
        }
        val before = photo.file.readBytes()
        val b = store.load(photo, 200)
        assertEquals(150, b.width); assertEquals(200, b.height)
        store.setRecipe(photo, Recipe(Look.TIDE))
        assertEquals(Look.TIDE, store.recipe(store.list().single()).look)
        assertArrayEquals(before, photo.file.readBytes())
        store.delete(photo)
        assertTrue(store.list().isEmpty())
    }

    @Test fun touchedSubjectScreen() {
        compose.mainClock.autoAdvance = false // the scan animation never ends
        compose.setContent { Camera(Coach.Scanning(android.graphics.PointF(0.68f, 0.62f)), Settings(context)) }
        compose.onNodeWithText("Guardo la scena…").assertExists()
    }

    private fun uriOf(name: String, bytes: ByteArray) =
        android.net.Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    @Test fun brokenModelsAreRejectedAndKeepThePreviousOne() = kotlinx.coroutines.runBlocking {
        val store = ModelStore(context) { throw IllegalArgumentException("unsupported") }
        for (bytes in listOf(ByteArray(0), ByteArray(5000), "<html>not found</html>".toByteArray(), "xxxxTFL3rest".toByteArray())) {
            store.install(uriOf("m.tflite", bytes))
            assertTrue(store.failed); assertFalse(store.busy); assertNull(store.file); assertNull(store.installed)
        }
        assertEquals(0, File(context.filesDir, "models").listFiles()!!.size)
        store.install(android.net.Uri.fromFile(File("/does/not/exist")))
        assertTrue(store.failed)
    }

    @Test fun lockedScreenOffersAnotherIdea() {
        val calls = ArrayList<String>()
        compose.setContent { Camera(Coach.Locked, Settings(context), "Gatto in giardino", on = { calls += it }) }
        screenshot("locked")
        compose.onNodeWithText("Gatto in giardino").assertIsDisplayed()
        compose.onNodeWithText("Un'altra idea").performClick()
        assertEquals(listOf("next"), calls)
    }

    @Test fun shippedVocabularyLoadsInBothLanguages() {
        val words = context.assets.open("describer.tsv").bufferedReader().readLines().filter { it.isNotEmpty() }
        val vectors = context.assets.open("describer.bin").readBytes()
        val n = vectors.size / words.size
        fun vector(name: String): FloatArray {
            val row = words.indexOfFirst { it.split('\t')[2] == name }
            return FloatArray(n) { vectors[row * n + it].toFloat() }
        }
        val it = org.shellcam.core.Describer(words, vectors, true)
        val en = org.shellcam.core.Describer(words, vectors, false)
        assertEquals("Gatto in giardino", it.describe(vector("Cat"), vector("Garden")))
        assertEquals("Cat in the garden", en.describe(vector("Cat"), vector("Garden")))
    }

    @Test fun aiGradingIsTheDefaultAndNamesWhatItSees() {
        val fresh = Settings(context)
        assertEquals(Look.AI, fresh.recipe.look)
        compose.setContent { ShellTheme { LookPicker(fresh.recipe, org.shellcam.core.Mood.SUNSET) {} } }
        compose.onNodeWithText("AI grading · Tramonto").assertIsDisplayed()
    }

    @Test fun gradingStaysInsideThePictureAndMatchesAtAnySize() {
        val recipe = Recipe(Look.AI, 1f, PhotoFrame.WHITE, mood = org.shellcam.core.Mood.SEA)
        val big = Developer.develop(scene(1200, 1600), recipe, 0)
        val small = Developer.develop(scene(300, 400), recipe, 0)
        assertEquals("frame untouched", 0xFFFBFAF6.toInt(), big.getPixel(5, 5))
        for ((x, y) in listOf(0.3f to 0.3f, 0.3f to 0.85f, 0.67f to 0.61f)) {
            val a = big.getPixel((x * big.width).toInt(), (y * big.height).toInt())
            val b = small.getPixel((x * small.width).toInt(), (y * small.height).toInt())
            for (s in listOf(0, 8, 16)) assertEquals((a shr s and 255).toFloat(), (b shr s and 255).toFloat(), 8f)
        }
        val plain = Developer.develop(scene(300, 400), Recipe(frame = PhotoFrame.WHITE), 0)
        assertNotEquals(plain.getPixel(100, 100), small.getPixel(100, 100))
    }

    @Test fun gradingBarPaintsThePhoto() {
        val before = scene()
        val after = Developer.develop(scene(), Recipe(Look.AI, 1f, mood = org.shellcam.core.Mood.SUNSET), 0)
        val recipe = Recipe(Look.AI, 1f, mood = org.shellcam.core.Mood.SUNSET)
        compose.setContent {
            ShellTheme {
                EditLayout(after.asImageBitmap(), recipe, true, {}, {}, {}, {}, {}, Grading(before.asImageBitmap(), 0.55f, true))
            }
        }
        screenshot("grading_bar")
        compose.onAllNodesWithText("AI grading · Tramonto").assertCountEquals(2) // on the picture and on the chip
        compose.onNodeWithText("Salva copia").assertIsNotEnabled()
    }

    @Test fun freshPhotoIsGradedAndThenReady() {
        val store = PhotoStore(context)
        val photo = Photo(store.newFile())
        photo.file.outputStream().use { scene(300, 400).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        store.setRecipe(photo, Recipe(Look.AI))
        compose.setContent {
            ShellTheme { EditScreen(photo, store, { _, r -> r.copy(mood = org.shellcam.core.Mood.SEA) }, fresh = true) {} }
        }
        // The bar runs, finishes and hands over the buttons.
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeBy(100)
            compose.onAllNodes(hasText("Salva copia") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("AI grading…").assertDoesNotExist()
        assertEquals(org.shellcam.core.Mood.SEA, store.recipe(photo).mood)
        store.delete(photo)
    }
}
