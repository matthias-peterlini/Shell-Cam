package org.shellcam.core

/**
 * A film-style look: a 4x5 colour matrix (Android ColorMatrix layout, offsets in 0..255)
 * plus grain and vignette. A matrix can be applied live by the GPU and identically to the
 * saved file, so what you see is what you get.
 */
enum class Look(val id: String, private val full: FloatArray, val grain: Float, val vignette: Float) {
    /** Graded for each single photo, see [Grade]: it has no fixed matrix. */
    AI("ai", IDENTITY, 0f, 0.12f),
    NATURAL("natural", IDENTITY, 0f, 0f),
    NACRE("nacre", chain(saturation(0.9f), contrast(0.94f), gain(1.05f, 1.02f, 1.0f), lift(9f, 7f, 8f)), 0.05f, 0f),
    AMBER("amber", chain(saturation(1.1f), contrast(1.06f), gain(1.08f, 1.0f, 0.86f), lift(4f, 2f, 0f)), 0.12f, 0.2f),
    TIDE("tide", chain(saturation(0.95f), contrast(1.05f), gain(0.93f, 1.01f, 1.09f), lift(0f, 3f, 8f)), 0.08f, 0.15f),
    CORAL("coral", chain(saturation(1.15f), contrast(1.0f), gain(1.09f, 0.98f, 0.96f), lift(6f, 2f, 5f)), 0.05f, 0f),
    REEF("reef", chain(saturation(1.4f), contrast(1.1f)), 0f, 0.1f),
    KELP("kelp", chain(saturation(0.85f), contrast(1.04f), gain(0.97f, 1.05f, 0.93f), lift(2f, 6f, 4f)), 0.12f, 0.15f),
    DRIFT("drift", chain(saturation(0.55f), contrast(0.86f), gain(1.05f, 1.01f, 0.94f), lift(20f, 17f, 14f)), 0.18f, 0.2f),
    DUSK("dusk", chain(saturation(1.05f), contrast(1.12f), gain(1.05f, 0.95f, 1.07f), lift(2f, 0f, 9f)), 0.12f, 0.35f),
    PEBBLE("pebble", chain(saturation(0f), contrast(1.05f)), 0.15f, 0.1f),
    ABYSS("abyss", chain(saturation(0f), contrast(1.4f), lift(-6f, -6f, -6f)), 0.28f, 0.45f);

    /** The matrix blended with "no change"; [strength] in 0..1. */
    fun matrix(strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        return FloatArray(20) { IDENTITY[it] + (full[it] - IDENTITY[it]) * s }
    }

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: NATURAL
    }
}

private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

private fun gain(r: Float, g: Float, b: Float) =
    floatArrayOf(r, 0f, 0f, 0f, 0f, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

private fun lift(r: Float, g: Float, b: Float) =
    floatArrayOf(1f, 0f, 0f, 0f, r, 0f, 1f, 0f, 0f, g, 0f, 0f, 1f, 0f, b, 0f, 0f, 0f, 1f, 0f)

private fun contrast(c: Float): FloatArray {
    val o = 127.5f * (1 - c)
    return floatArrayOf(c, 0f, 0f, 0f, o, 0f, c, 0f, 0f, o, 0f, 0f, c, 0f, o, 0f, 0f, 0f, 1f, 0f)
}

private fun saturation(s: Float): FloatArray {
    val r = 0.2126f * (1 - s); val g = 0.7152f * (1 - s); val b = 0.0722f * (1 - s)
    return floatArrayOf(r + s, g, b, 0f, 0f, r, g + s, b, 0f, 0f, r, g, b + s, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
}

/** Applies the operations left to right. */
private fun chain(vararg ops: FloatArray): FloatArray = ops.reduce { first, then ->
    FloatArray(20) { i ->
        val row = i / 5
        val col = i % 5
        var v = if (col == 4) then[row * 5 + 4] else 0f
        for (k in 0 until 4) v += then[row * 5 + k] * first[k * 5 + col]
        v
    }
}
