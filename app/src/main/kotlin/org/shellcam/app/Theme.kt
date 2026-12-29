package org.shellcam.app

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import org.shellcam.core.Look
import org.shellcam.core.Mood

val Ink = Color(0xFF0E0F12)
val Panel = Color(0xFF1B1D22)
val Foam = Color(0xFFF4F1EC)
val Mist = Color(0xFFA9ABB3)
val Shell = Color(0xFFF3C9B5)

@Composable
fun ShellTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = Shell, onPrimary = Ink, background = Ink, onBackground = Foam, surface = Panel, onSurface = Foam,
        surfaceVariant = Color(0xFF2A2D34), onSurfaceVariant = Mist, secondaryContainer = Color(0xFF3A302C), onSecondaryContainer = Shell,
        surfaceContainerLow = Panel, surfaceContainerHigh = Panel,
    ),
    content = content,
)

/** The coach button: a small pearl. */
@Composable
fun Pearl(modifier: Modifier = Modifier) = Canvas(modifier) {
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(
        0f to Color.White, 0.45f to Color(0xFFF7E9E4), 0.75f to Color(0xFFDCCFE0), 1f to Color(0xFF9FB4C4),
        center = center - Offset(r * 0.3f, r * 0.35f), radius = r * 1.5f,
    ), r)
    drawCircle(Color.White.copy(alpha = 0.9f), r * 0.16f, center - Offset(r * 0.38f, r * 0.42f))
}

val Look.label: Int
    get() = when (this) {
        Look.AI -> R.string.look_ai
        Look.NATURAL -> R.string.look_natural
        Look.NACRE -> R.string.look_nacre
        Look.AMBER -> R.string.look_amber
        Look.TIDE -> R.string.look_tide
        Look.CORAL -> R.string.look_coral
        Look.REEF -> R.string.look_reef
        Look.KELP -> R.string.look_kelp
        Look.DRIFT -> R.string.look_drift
        Look.DUSK -> R.string.look_dusk
        Look.PEBBLE -> R.string.look_pebble
        Look.ABYSS -> R.string.look_abyss
    }

val Mood.label: Int
    get() = when (this) {
        Mood.NEUTRAL -> R.string.mood_neutral
        Mood.PORTRAIT -> R.string.mood_portrait
        Mood.FOOD -> R.string.mood_food
        Mood.NATURE -> R.string.mood_nature
        Mood.SEA -> R.string.mood_sea
        Mood.SUNSET -> R.string.mood_sunset
        Mood.NIGHT -> R.string.mood_night
        Mood.CITY -> R.string.mood_city
        Mood.SNOW -> R.string.mood_snow
    }
