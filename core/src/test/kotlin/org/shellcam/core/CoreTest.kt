package org.shellcam.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.*

class ComposerTest {
    private val w = 96
    private val h = 128

    private fun scene(vararg spots: Pair<Box, Int>) = RgbFrame(w, h, IntArray(w * h) { i ->
        val x = (i % w + 0.5f) / w
        val y = (i / w + 0.5f) / h
        spots.firstOrNull { it.first.contains(x, y) }?.second ?: 0xFF708070.toInt()
    })

    private fun assertInside(s: Shot) {
        assertTrue(s.box.left >= -1e-4 && s.box.top >= -1e-4 && s.box.right <= 1.0001 && s.box.bottom <= 1.0001, "$s")
        assertEquals(s.box.width, s.box.height, 1e-4f)
        assertTrue(s.zoom in 0.999f..6.1f)
    }

    @Test fun findsSmallColourfulObjectWithoutDetector() {
        val spot = Box(0.68f, 0.62f, 0.82f, 0.73f)
        val shots = Composer().compose(scene(spot to 0xFFE02020.toInt()), emptyList())
        val best = shots.first()
        shots.forEach(::assertInside)
        assertTrue(best.zoom > 1.3f, "should get closer: $best")
        assertTrue(best.box.intersectionArea(spot) / spot.area > 0.98f, "must not cut: $best")
    }

    @Test fun portraitPutsFaceInUpperPartWithHeadroom() {
        val face = Box(0.60f, 0.40f, 0.72f, 0.50f)
        val best = Composer().compose(scene(face to 0xFFE0B090.toInt()), listOf(Subject(face, SubjectKind.FACE, 0.95f))).first()
        assertInside(best)
        assertEquals(Reason.PORTRAIT, best.reason)
        val y = (face.centerY - best.box.top) / best.box.height
        assertTrue(y in 0.25f..0.48f, "eyes at $y")
        assertTrue(best.box.top < face.top && best.box.left < face.left && best.box.right > face.right)
    }

    @Test fun groupKeepsEveryFace() {
        val faces = listOf(0.25f, 0.5f, 0.75f).map { Box(it - 0.05f, 0.42f, it + 0.05f, 0.5f) }
        val best = Composer().compose(
            scene(*faces.map { it to 0xFFE0B090.toInt() }.toTypedArray()), faces.map { Subject(it, SubjectKind.FACE, 0.9f) },
        ).first()
        assertEquals(Reason.GROUP, best.reason)
        faces.forEach { assertTrue(best.box.intersectionArea(it) / it.area > 0.99f, "$best cuts $it") }
    }

    @Test fun flatSceneStaysWide() {
        val best = Composer().compose(scene(), emptyList()).first()
        assertInside(best)
        assertTrue(best.zoom < 1.2f, "$best")
    }

    @Test fun alternativesDiffer() {
        val shots = Composer().compose(
            scene(Box(0.1f, 0.1f, 0.25f, 0.2f) to 0xFFFF0000.toInt()),
            listOf(Subject(Box(0.6f, 0.6f, 0.8f, 0.8f), SubjectKind.ANIMAL, 0.9f)),
        )
        for (a in shots) for (b in shots) if (a !== b) assertTrue(a.box.iou(b.box) <= 0.6f)
    }

    @Test fun randomInputsNeverBreak() {
        val r = Random(1)
        repeat(60) {
            val subjects = List(r.nextInt(6)) {
                val x = r.nextFloat(); val y = r.nextFloat()
                Subject(Box(x - r.nextFloat() / 2, y - r.nextFloat() / 2, x + r.nextFloat() / 2, y + r.nextFloat() / 2).clamped(),
                    SubjectKind.entries.random(r), r.nextFloat())
            }
            val shots = Composer().compose(RgbFrame(w, h, IntArray(w * h) { r.nextInt() }), subjects)
            assertTrue(shots.isNotEmpty())
            shots.forEach { assertInside(it); assertTrue(it.score.isFinite()) }
        }
    }
}

/** A procedural world the test camera can look at from different positions. */
private fun view(cx: Float, cy: Float, scale: Float = 1f, gain: Float = 1f, seed: Int = 7, noise: Float = 3f): LumaFrame {
    val r = Random(seed)
    val blobs = List(40) { floatArrayOf(r.nextFloat() * 3 - 1, r.nextFloat() * 3 - 1, 0.03f + r.nextFloat() * 0.12f, r.nextFloat() * 160 - 80) }
    val n = Random(cx.hashCode() + cy.hashCode())
    val w = 96; val h = 128
    return LumaFrame(w, h, FloatArray(w * h) { i ->
        val x = 0.5f + ((i % w + 0.5f) / w - 0.5f) / scale + cx
        val y = 0.5f + ((i / w + 0.5f) / h - 0.5f) / scale + cy
        var v = 110f + 10 * sin(x * 9) + 10 * sin(y * 7)
        for (b in blobs) if (abs(x - b[0]) < b[2] && abs(y - b[1]) < b[2]) v += b[3]
        (v * gain + n.nextFloat() * noise).coerceIn(0f, 255f)
    })
}

class TrackingTest {
    @Test fun recoversShiftScaleAndExposure() {
        val tracker = SceneTracker(view(0f, 0f))
        for ((cx, cy, s) in listOf(Triple(0.1f, -0.05f, 1f), Triple(0.3f, 0.25f, 1.03f), Triple(-0.35f, 0.1f, 1f))) {
            val pose = assertNotNull(tracker.track(view(cx, cy, s, gain = 0.8f)))
            assertEquals(-cx * s, pose.dx, 0.025f)
            assertEquals(-cy * s, pose.dy, 0.025f)
            assertEquals(s, pose.scale, 0.05f)
        }
    }

    @Test fun rejectsAnotherSceneAndDarkness() {
        val tracker = SceneTracker(view(0f, 0f))
        assertNull(tracker.track(view(0f, 0f, seed = 99)))
        assertNull(tracker.track(LumaFrame(96, 128, FloatArray(96 * 128) { 5f })))
    }

    @Test fun followingTheHintsLocks() {
        val shot = Shot(Box.centered(0.7f, 0.35f, 0.5f), 1f, Reason.THIRDS)
        val session = AimSession(view(0f, 0f), shot)
        var x = 0f; var y = 0f
        var state: AimState = AimState.Lost
        for (step in 0 until 60) {
            state = session.update(view(x, y), step * 66L)
            if (state !is AimState.Aiming) break
            when (state.direction) {
                Direction.RIGHT -> x += 0.02f
                Direction.LEFT -> x -= 0.02f
                Direction.DOWN -> y += 0.02f
                Direction.UP -> y -= 0.02f
                Direction.HOLD -> {}
            }
        }
        val locked = assertIs<AimState.Locked>(state)
        assertEquals(2f, locked.zoom, 0.15f)
        assertEquals(0.2f, x, 0.05f)
        assertEquals(-0.15f, y, 0.05f)
    }

    @Test fun givesUpWhenSceneIsGone() {
        val session = AimSession(view(0f, 0f), Shot(Box.centered(0.5f, 0.3f, 0.5f), 1f, Reason.THIRDS))
        session.update(view(0f, 0f), 0)
        assertIs<AimState.Aiming>(session.update(view(0f, 0f, seed = 99), 500))
        assertIs<AimState.Lost>(session.update(view(0f, 0f, seed = 99), 2000))
    }

    @Test fun fastEnoughForLiveUse() {
        val tracker = SceneTracker(view(0f, 0f))
        val f = view(0.2f, 0.1f)
        repeat(20) { tracker.track(f) }
        val t = System.nanoTime()
        repeat(20) { tracker.track(f) }
        val ms = (System.nanoTime() - t) / 20e6
        println("tracking: ${(ms * 10).roundToInt() / 10.0} ms/frame")
        assertTrue(ms < 60)
    }
}

class LookTest {
    private fun apply(m: FloatArray, r: Float, g: Float, b: Float) =
        FloatArray(3) { m[it * 5] * r + m[it * 5 + 1] * g + m[it * 5 + 2] * b + m[it * 5 + 4] }

    @Test fun zeroStrengthChangesNothing() = Look.entries.forEach {
        assertContentEquals(Look.NATURAL.matrix(1f), it.matrix(0f))
    }

    @Test fun monochromeLooksAreGrey() = listOf(Look.PEBBLE, Look.ABYSS).forEach {
        val c = apply(it.matrix(1f), 200f, 40f, 90f)
        assertEquals(c[0], c[1], 0.01f); assertEquals(c[1], c[2], 0.01f)
    }

    @Test fun midGreyStaysMidGrey() = Look.entries.forEach {
        apply(it.matrix(1f), 128f, 128f, 128f).forEach { v -> assertTrue(v in 105f..160f, "${it.id} $v") }
    }
}

class ChosenSubjectTest {
    private val w = 96
    private val h = 128
    private val big = Box(0.05f, 0.1f, 0.45f, 0.4f)
    private val small = Box(0.7f, 0.7f, 0.85f, 0.8f)
    private val frame = RgbFrame(w, h, IntArray(w * h) {
        val x = (it % w + 0.5f) / w; val y = (it / w + 0.5f) / h
        if (big.contains(x, y)) 0xFFFF0000.toInt() else if (small.contains(x, y)) 0xFF507090.toInt() else 0xFF708070.toInt()
    })
    private fun mask(vararg boxes: Box) = Mask(w, h, FloatArray(w * h) {
        if (boxes.any { b -> b.contains((it % w + 0.5f) / w, (it / w + 0.5f) / h) }) 0.9f else 0.05f
    })

    @Test fun framesWhatWasTappedNotWhatStandsOut() {
        val detected = listOf(Subject(big, SubjectKind.ANIMAL, 0.95f))
        val chosen = subjectAt(0.78f, 0.75f, mask(small), detected)
        assertEquals(SubjectKind.SALIENT, chosen.kind)
        val shots = Composer().compose(frame, detected, chosen)
        assertTrue(shots.isNotEmpty())
        shots.forEach { assertTrue(it.box.intersectionArea(small) / small.area > 0.95f, "$it") }
        assertTrue(shots.first().zoom > 1.5f)
    }

    @Test fun regionIsTheOneUnderTheFinger() {
        val m = mask(big, small)
        assertTrue(assertNotNull(m.regionAt(0.78f, 0.75f)).iou(small) > 0.85f)
        assertTrue(assertNotNull(m.regionAt(0.87f, 0.75f)).iou(small) > 0.85f, "near miss")
        assertNull(m.regionAt(0.5f, 0.95f))
        assertTrue(assertNotNull(m.mainRegion()).iou(big) > 0.85f)
        assertNull(mask().mainRegion())
    }

    @Test fun fallsBackWhenSegmentationFails() {
        val dog = Subject(big, SubjectKind.ANIMAL, 0.6f)
        assertEquals(SubjectKind.ANIMAL, subjectAt(0.2f, 0.2f, null, listOf(dog)).kind)
        val nothing = subjectAt(0.98f, 0.02f, mask(), emptyList())
        assertTrue(nothing.box.right <= 1f && nothing.box.top >= 0f)
        assertTrue(Composer().compose(frame, emptyList(), nothing).isNotEmpty())
    }

    @Test fun tappingAFaceMakesAPortrait() {
        val a = Subject(Box(0.2f, 0.4f, 0.3f, 0.48f), SubjectKind.FACE, 0.9f)
        val b = Subject(Box(0.7f, 0.4f, 0.8f, 0.48f), SubjectKind.FACE, 0.9f)
        val best = Composer().compose(frame, listOf(a, b), subjectAt(0.75f, 0.44f, null, listOf(a, b))).first()
        assertEquals(Reason.PORTRAIT, best.reason)
        assertTrue(best.box.contains(0.75f, 0.44f) && !best.box.contains(0.25f, 0.44f), "$best")
    }

    @Test fun dedicatedModelBeatsContrast() {
        val best = Composer().compose(frame, listOf(Subject(small, SubjectKind.SALIENT, 0.95f))).first()
        assertTrue(best.box.intersectionArea(small) / small.area > 0.95f, "$best")
        assertTrue(best.box.intersectionArea(big) / big.area < 0.5f, "$best")
    }

    @Test fun eyeOfAnAnimalIsNotTheSubject() {
        val eye = Subject(Box(0.1f, 0.3f, 0.35f, 0.42f), SubjectKind.SALIENT, 0.9f)
        val cat = Subject(Box(0f, 0.05f, 1f, 1f), SubjectKind.ANIMAL, 0.8f)
        assertTrue(Composer().compose(frame, listOf(cat, eye)).first().zoom < 1.5f)
    }

    @Test fun tensorLayoutsAndScales() {
        val f = RgbFrame(2, 1, intArrayOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt()))
        val last = SubjectTensor.encode(f, false)
        val first = SubjectTensor.encode(f, true)
        for (i in 0..1) for (c in 0..2) assertEquals(last[i * 3 + c], first[c * 2 + i])
        assertEquals((1 - 0.485f) / 0.229f, last[0], 1e-4f)
        assertEquals((1 - 0.406f) / 0.225f, last[5], 1e-4f)
        assertContentEquals(floatArrayOf(0.25f, 0.5f), SubjectTensor.decode(listOf(floatArrayOf(0f, 1f), floatArrayOf(0.5f, 0f)), 2, 1).values)
        assertContentEquals(floatArrayOf(0f, 1f), SubjectTensor.decode(listOf(floatArrayOf(-9f, 4f)), 2, 1).values)
        assertFails { SubjectTensor.decode(listOf(floatArrayOf(Float.NaN, 1f)), 2, 1) }
    }
}

class PhotographicTest {
    private fun scene(vararg b: Box) = RgbFrame(96, 128, IntArray(96 * 128) { i ->
        if (b.any { it.contains((i % 96 + 0.5f) / 96, (i / 96 + 0.5f) / 128) }) 0xFFD04020.toInt() else 0xFF708070.toInt()
    })

    @Test fun smallFarSubjectGetsARealCloseUp() {
        val bird = Box(0.62f, 0.3f, 0.72f, 0.38f)
        val shots = Composer().compose(scene(bird), listOf(Subject(bird, SubjectKind.ANIMAL, 0.9f)))
        assertTrue(shots.first().zoom > 4f, "${shots.first()}")
        shots.forEach { assertTrue(it.box.intersectionArea(bird) / bird.area > 0.97f, "$it") }
    }

    @Test fun ideasAreDifferentPhotos() {
        val cup = Box(0.35f, 0.4f, 0.6f, 0.6f)
        val shots = Composer().compose(scene(cup), listOf(Subject(cup, SubjectKind.OBJECT, 0.9f)))
        assertEquals(3, shots.size)
        assertTrue(shots.map { it.reason }.toSet().size >= 2, "$shots")
        assertTrue(shots.maxOf { it.zoom } / shots.minOf { it.zoom } > 1.5f, "$shots")
        shots.forEach { assertEquals(cup, it.subject?.box) }
    }

    @Test fun lensLimitIsRespected() {
        val bird = Box(0.62f, 0.3f, 0.66f, 0.33f)
        Composer(2f).compose(scene(bird), listOf(Subject(bird, SubjectKind.ANIMAL, 0.9f))).forEach { assertTrue(it.zoom <= 2.01f) }
    }

    @Test fun strongZoomIsAimedInTwoSteps() {
        val target = Box.centered(0.51f, 0.49f, 0.2f)
        assertNull(Approach.plan(Box.centered(0.5f, 0.5f, 0.5f)))
        val step = assertNotNull(Approach.plan(target))
        assertEquals(0.62f, step.box.width, 1e-3f)
        // Total zoom is the same as going there directly.
        assertEquals(1 / target.width, step.factor / step.box.width, 1e-3f)
        // Aiming continues in the closer view until the residual error is gone.
        val session = AimSession(view(0f, 0f), Shot(step.box, 1f, Reason.DETAIL))
        assertIs<AimState.Aiming>(session.update(view(0f, 0f), 0))
        session.update(view(0.03f, -0.03f), 100)
        val end = assertIs<AimState.Locked>(session.update(view(0.03f, -0.03f), 700))
        assertEquals(1 / 0.62f, end.zoom, 0.1f)
    }
}

class DescriberTest {
    // Every word is an axis: a vector along it means that word for sure.
    private val words = listOf("subject\tanimal\tDog\t\tCane\t", "subject\tanimal\tFox\t\tVolpe\t", "subject\tperson\tRunner\t\tCorridore\t",
        "subject\tview\tMountain\t\tMontagna\t", "subject\tobject\tTable\t\tTavolo\t", "subject\tobject\tHat\t\tCappello\t",
        "scene\t\tBeach\ton the beach\tSpiaggia\tin spiaggia", "scene\t\tDining table\tat the table\tTavola\ta tavola", "scene\t\t\t\t\t")
    private val it = Describer(words, ByteArray(81) { i -> if (i % 10 == 0) 127 else 0 }, true)
    private fun v(vararg axes: Int) = FloatArray(9) { if (it in axes) 1f else 0f }

    @Test fun composesSubjectAndPlace() {
        assertEquals("Cane in spiaggia", it.describe(v(0), v(6)))
        assertEquals("Cane", it.describe(v(0), v(8)), "neutral background")
        assertEquals("Spiaggia", it.describe(null, v(6)))
        assertNull(it.describe(null, v(8)))
        assertEquals("Montagna", it.describe(v(3), v(6)), "scenery needs no place")
        assertEquals("Tavolo", it.describe(v(4), v(7)), "no repetition")
    }

    @Test fun peopleAreCountedAndNeverCalledHats() {
        assertEquals("3 persone in spiaggia", it.describe(v(5), v(6), SubjectKind.FACE, 3))
        assertEquals("Corridore", it.describe(v(5, 2), v(8), SubjectKind.PERSON, 1))
    }

    @Test fun synonymsAddUp() {
        val coffee = listOf("Coffee\t\tCaffè", "Coffee\t\tCaffè", "Tea\t\tTè", "Soup\t\tZuppa").map { "subject\tfood\t$it\t" } + "scene\t\t\t\t\t"
        val d = Describer(coffee, ByteArray(25) { i -> if (i % 6 == 0) 127 else 0 }, true)
        assertEquals("Caffè", d.describe(floatArrayOf(1f, 1f, 1f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 0f, 1f)))
    }

    @Test fun staysGeneralOrSilentWhenUnsure() {
        val en = Describer(words, ByteArray(81) { i -> if (i % 10 == 0) 127 else 0 }, false)
        assertEquals("Dog", en.describe(v(0), v(8)))
        assertNull(it.describe(v(0, 2, 3, 4, 5), v(8)), "five equally likely words")
        assertFails { Describer(words, ByteArray(80), true) }
    }
}

class GradeTest {
    private fun rgb(r: Int, g: Int, b: Int) = 255 shl 24 or (r shl 16) or (g shl 8) or b
    private fun Int.ch(k: Int) = this shr (16 - 8 * k) and 255
    private val random = kotlin.random.Random(7)
    private val photo = RgbFrame(64, 64, IntArray(4096) {
        val v = 40 + it / 4096f * 150
        rgb((v + random.nextInt(30)).toInt(), (v + random.nextInt(20)).toInt(), (v + random.nextInt(35)).toInt())
    })
    private fun Grade.of(p: Int) = intArrayOf(p).also { apply(it) }[0]

    @Test fun zeroStrengthChangesNothing() {
        val g = Grade.of(photo, Mood.FOOD, 0f)
        repeat(500) { val p = random.nextInt() or (255 shl 24); assertEquals(p, g.of(p)) }
    }

    @Test fun greysStayCalmAndNeverInvert() = Mood.entries.forEach { mood ->
        val g = Grade.of(photo, mood, 1f)
        var last = -1f
        for (v in 0..255) {
            val p = g.of(rgb(v, v, v))
            val c = List(3) { p.ch(it) }
            assertTrue(c.max() - c.min() <= 45, "$mood $v $c")
            val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
            assertTrue(y >= last - 1f, "$mood $v")
            last = y
        }
        assertTrue(last > 235f)
    }

    @Test fun darkPhotosAreLiftedButNightStaysNight() {
        val dark = RgbFrame(64, 64, IntArray(4096) { val v = 10 + it % 60; rgb(v, v, v) })
        val day = Grade.of(dark, Mood.NEUTRAL, 1f).of(rgb(40, 40, 40)).ch(1)
        val night = Grade.of(dark, Mood.NIGHT, 1f).of(rgb(40, 40, 40)).ch(1)
        assertTrue(day > 50, "$day"); assertTrue(night < day, "$night $day")
    }

    @Test fun castIsReducedExceptAtSunset() {
        val orange = RgbFrame(64, 64, IntArray(4096) { val v = 60 + it % 120; rgb(v + 24, v + 4, v - 6) })
        fun cast(m: Mood) = Grade.of(orange, m, 1f).of(rgb(144, 124, 114)).let { it.ch(0) - it.ch(2) }
        assertTrue(cast(Mood.NEUTRAL) < cast(Mood.SUNSET) - 10)
    }

    @Test fun skinKeepsItsHue() = Mood.entries.filter { it != Mood.SUNSET }.forEach { mood ->
        val p = Grade.of(photo, mood, 1f).of(rgb(205, 155, 130))
        val hue = 60f * (p.ch(1) - p.ch(2)) / (p.ch(0) - p.ch(2))
        assertTrue(p.ch(0) > p.ch(1) && p.ch(1) > p.ch(2) && hue in 12f..36f, "$mood $hue")
    }

    @Test fun livePreviewIsClose() = Mood.entries.forEach { mood ->
        val g = Grade.of(photo, mood, 0.8f)
        val m = g.matrix(photo)
        var error = 0f
        for (p in photo.pixels) for (k in 0..2)
            error += kotlin.math.abs(m[k * 5] * p.ch(0) + m[k * 5 + 1] * p.ch(1) + m[k * 5 + 2] * p.ch(2) + m[k * 5 + 4] - g.of(p).ch(k))
        assertTrue(error / photo.pixels.size / 3 < 6f, "$mood ${error / photo.pixels.size / 3}")
    }
}

class GlideTest {
    @Test fun movesEvenlyFromOneZoomToTheOther() {
        assertEquals(1f, Glide.at(1f, 4f, 0f), 0.001f)
        assertEquals(2f, Glide.at(1f, 4f, 0.5f), 0.001f) // half way to the eye, not to the number
        assertEquals(4f, Glide.at(1f, 4f, 1.7f), 0.001f)
        assertEquals(1f, Glide.at(4f, 1f, 1f), 0.001f)
        var last = 1f
        for (i in 1..20) Glide.at(1f, 6f, i / 20f).also { assertTrue(it >= last); last = it }
    }

    @Test fun biggerJumpsTakeLongerButNeverTooLong() {
        assertEquals(0L, Glide.duration(2f, 2f))
        assertTrue(Glide.duration(1f, 2f) in 400..700)
        assertEquals(Glide.duration(1f, 3f), Glide.duration(3f, 1f))
        assertEquals(900L, Glide.duration(1f, 10f))
    }
}
