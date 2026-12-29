package org.shellcam.core

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Puts a scene into words by comparing image vectors with those of a fixed vocabulary
 * (see tools/build_describer.py). It would rather say less than guess.
 */
class Describer(words: List<String>, packed: ByteArray, italian: Boolean) {
    private class Word(val group: String, val name: String, val place: String, val vector: FloatArray)

    private val subjects = ArrayList<Word>()
    private val scenes = ArrayList<Word>()
    private val moods = ArrayList<Word>()
    private val generic: Map<String, String> =
        if (italian) mapOf("person" to "Persona", "animal" to "Animale", "plant" to "Pianta", "food" to "Cibo", "vehicle" to "Veicolo")
        else mapOf("person" to "Person", "animal" to "Animal", "plant" to "Plant", "food" to "Food", "vehicle" to "Vehicle")
    private val people = if (italian) "persone" else "people"

    init {
        require(words.isNotEmpty() && packed.size % words.size == 0) { "vocabulary does not match its vectors" }
        val n = packed.size / words.size
        words.forEachIndexed { row, line ->
            val f = line.split('\t')
            require(f.size == 6) { "bad vocabulary line: $line" }
            val vector = unit(FloatArray(n) { packed[row * n + it].toFloat() })
            val (name, place) = if (italian) f[4] to f[5] else f[2] to f[3]
            (when (f[0]) { "subject" -> subjects; "scene" -> scenes; else -> moods }) += Word(f[1], name, place, vector)
        }
    }

    /**
     * @param subject vector of the picture around the subject, if there is one
     * @param scene vector of the whole view
     * @param faces how many people the photo is about, when they are its subject
     */
    fun describe(subject: FloatArray?, scene: FloatArray, kind: SubjectKind? = null, faces: Int = 0): String? {
        val where = best(scenes, scene).takeIf { it.second >= SURE_PLACE && it.first.name.isNotEmpty() }?.first
        val what = subject?.let { name(it, kind, faces) } ?: return where?.name
        val (text, scenery) = what
        // "Mountain in the mountains", "Table at the table": the subject says it all.
        if (where == null || scenery || where.name.take(4).equals(text.take(4), ignoreCase = true)) return text
        return "$text ${where.place}"
    }

    /** The kind of picture, for [Grade]; neutral unless it is clear. */
    fun mood(scene: FloatArray): Mood {
        val p = probabilities(moods, scene)
        val best = moods.indices.groupBy { moods[it].group }.mapValues { (_, i) -> i.sumOf { p[it].toDouble() } }.maxByOrNull { it.value }
        return if (best == null || best.value < SURE_MOOD) Mood.NEUTRAL else Mood.byId(best.key) ?: Mood.NEUTRAL
    }

    private fun name(v: FloatArray, kind: SubjectKind?, faces: Int): Pair<String, Boolean>? {
        if (faces > 1) return "$faces $people" to false
        // Trust the detector about what sort of thing it is, and look for the right word within it.
        val group = when (kind) {
            SubjectKind.FACE, SubjectKind.PERSON -> "person"
            SubjectKind.ANIMAL -> "animal"
            SubjectKind.FOOD -> "food"
            else -> null
        }
        val pool = if (group == null) subjects else subjects.filter { it.group == group }
        val p = probabilities(pool, v)
        // Several prompts may share a name (espresso, cappuccino: a cup of coffee): their chances add up.
        val top = pool.indices.groupBy { pool[it].name }.values.maxByOrNull { same -> same.sumOf { p[it].toDouble() } } ?: return null
        if (top.sumOf { p[it].toDouble() } >= SURE) return pool[top[0]].name to (pool[top[0]].group == "view")
        if (group != null) return generic[group]?.let { it to false }
        val sums = pool.indices.groupBy { pool[it].group }.mapValues { (_, i) -> i.sumOf { p[it].toDouble() } }
        val family = sums.maxByOrNull { it.value } ?: return null
        return if (family.value >= SURE_FAMILY) generic[family.key]?.let { it to false } else null
    }

    private fun best(pool: List<Word>, v: FloatArray): Pair<Word, Float> {
        val p = probabilities(pool, v)
        val i = p.indices.maxByOrNull { p[it] }!!
        return pool[i] to p[i]
    }

    private fun probabilities(pool: List<Word>, image: FloatArray): FloatArray {
        val v = unit(image)
        val s = FloatArray(pool.size) { i -> var d = 0f; val w = pool[i].vector; for (k in v.indices) d += v[k] * w[k]; d * SCALE }
        val max = s.maxOrNull() ?: return s
        var sum = 0f
        for (i in s.indices) { s[i] = exp(s[i] - max); sum += s[i] }
        for (i in s.indices) s[i] /= sum
        return s
    }

    private fun unit(v: FloatArray): FloatArray {
        var n = 0f
        for (x in v) n += x * x
        n = sqrt(n).coerceAtLeast(1e-6f)
        return FloatArray(v.size) { v[it] / n }
    }

    private companion object {
        // Chosen on 630 labelled photos: above SURE the exact word is right 4 times out of 5.
        const val SCALE = 50f
        const val SURE = 0.4
        const val SURE_FAMILY = 0.7
        const val SURE_PLACE = 0.5f
        const val SURE_MOOD = 0.5
    }
}
