package org.shellcam.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.shellcam.core.Look
import org.shellcam.core.Mood

enum class PhotoFrame(val label: Int) {
    NONE(R.string.frame_none), WHITE(R.string.frame_white), INSTANT(R.string.frame_instant), DARK(R.string.frame_dark)
}

/** How a photo is developed. Stored next to each original so it can always be changed. */
data class Recipe(
    val look: Look = Look.NATURAL,
    val strength: Float = 0.8f,
    val frame: PhotoFrame = PhotoFrame.NONE,
    val stamp: Boolean = false,
    /** What AI grading recognised in this photo; null until it has looked. */
    val mood: Mood? = null,
) {
    fun encode() = listOf(look.id, strength, frame.name, stamp, mood?.name.orEmpty()).joinToString(";")

    companion object {
        fun decode(text: String?): Recipe {
            val p = text?.trim()?.split(";") ?: return Recipe()
            return Recipe(
                Look.byId(p.getOrNull(0)),
                p.getOrNull(1)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.8f,
                PhotoFrame.entries.firstOrNull { it.name == p.getOrNull(2) } ?: PhotoFrame.NONE,
                p.getOrNull(3) == "true",
                Mood.byId(p.getOrNull(4)),
            )
        }
    }
}

/** User preferences, observable by Compose and persisted on every change. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private var recipeState by mutableStateOf(prefs.getString("recipe", null)?.let(Recipe::decode) ?: Recipe(Look.AI))
    private var autoShootState by mutableStateOf(prefs.getBoolean("autoShoot", false))
    private var tapState by mutableStateOf(prefs.getBoolean("tapSubject", true))
    private var describeState by mutableStateOf(prefs.getBoolean("describe", true))
    private var gridState by mutableStateOf(prefs.getBoolean("grid", true))
    private var countState by mutableStateOf(prefs.getInt("seriesCount", 1))
    private var intervalState by mutableStateOf(prefs.getInt("seriesInterval", 2))

    var recipe: Recipe
        get() = recipeState
        set(v) { recipeState = v; prefs.edit().putString("recipe", v.encode()).apply() }
    var autoShoot: Boolean
        get() = autoShootState
        set(v) { autoShootState = v; prefs.edit().putBoolean("autoShoot", v).apply() }
    /** Touching the viewfinder picks the subject; otherwise it only focuses. */
    var tapSubject: Boolean
        get() = tapState
        set(v) { tapState = v; prefs.edit().putBoolean("tapSubject", v).apply() }
    /** Say what is in the picture. */
    var describe: Boolean
        get() = describeState
        set(v) { describeState = v; prefs.edit().putBoolean("describe", v).apply() }
    var grid: Boolean
        get() = gridState
        set(v) { gridState = v; prefs.edit().putBoolean("grid", v).apply() }
    /** 1 = single photo. */
    var seriesCount: Int
        get() = countState
        set(v) { countState = v; prefs.edit().putInt("seriesCount", v).apply() }
    var seriesInterval: Int
        get() = intervalState
        set(v) { intervalState = v; prefs.edit().putInt("seriesInterval", v).apply() }
}
