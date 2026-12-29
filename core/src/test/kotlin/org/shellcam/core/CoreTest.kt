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
        assertTrue(s.zoom in 0.999f..4.2f)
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
        for (a in shots) for (b in shots) if (a !== b) assertTrue(a.box.iou(b.box) <= 0.55f)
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
