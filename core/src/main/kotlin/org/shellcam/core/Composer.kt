package org.shellcam.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Why a framing was chosen; the UI turns it into a short explanation. */
enum class Reason { PORTRAIT, GROUP, THIRDS, CENTERED, CLOSER, CLEANER, WIDE, DETAIL, SPACE }

/** Three ways a photographer would shoot the same subject. */
private enum class Style(val bias: Float) {
    /** The subject fills most of the frame. */
    CLASSIC(0f),
    /** Right on top of it: nothing but the subject. */
    DETAIL(-0.06f),
    /** Small in the frame, on the thirds, with room around. */
    SPACE(-0.3f),
}

/** A framing with the same aspect ratio as the scanned image, so [box] is square in normalised units. */
data class Shot(
    val box: Box,
    val score: Float,
    val reason: Reason,
    /** What the photo is about, in scan coordinates; null for a view as a whole. */
    val subject: Subject? = null,
    /** Where focus and exposure belong, in scan coordinates. */
    val focusX: Float = box.centerX,
    val focusY: Float = box.centerY,
) {
    /** Zoom to apply once the camera points at the centre of [box]. */
    val zoom get() = 1f / box.width
}

/**
 * Picks the best photos hidden in a scene: generates many candidate framings around
 * the subjects and scores them with classic composition rules.
 *
 * @param maxZoom how far the lens may still zoom in from the scanned view
 */
class Composer(private val maxZoom: Float = 6f) {

    /** @param chosen what the user pointed at: every framing is then built around it. */
    fun compose(frame: RgbFrame, detected: List<Subject>, chosen: Subject? = null, count: Int = 3): List<Shot> {
        val saliency = SaliencyMap.of(frame)
        var subjects = pickSubjects(detected, saliency)
        if (chosen != null) {
            val main = chosenTarget(chosen, detected)
            subjects = listOf(main) + subjects.filter { it.people == 1 && it.box.iou(main.box) < 0.5f && !main.box.contains(it.focusX, it.focusY) }
        }
        val best = candidates(if (chosen != null) subjects.take(1) else subjects)
            .map { it to score(it, subjects, saliency) }
            .groupBy { (c, _) -> c.target to c.style }
            .values.flatMap { same -> same.sortedByDescending { it.second.score }.take(3) }

        // The best first, then ideas that really differ: another way to shoot it, or another subject.
        val picked = ArrayList<Pair<Candidate, Shot>>()
        while (picked.size < count) {
            picked += best.filter { (_, shot) -> picked.none { it.second.box.iou(shot.box) > 0.6f } }.maxByOrNull { (c, shot) ->
                shot.score - (if (picked.any { it.first.style == c.style }) 0.25f else 0f) - if (picked.any { it.first.target == c.target }) 0.1f else 0f
            } ?: break
        }
        return picked.map { it.second }
    }

    private class Target(val box: Box, val focusX: Float, val focusY: Float, val kind: SubjectKind, val people: Int, val weight: Float, val tight: Box = box)

    private fun pickSubjects(detected: List<Subject>, saliency: SaliencyMap): List<Target> {
        val targets = ArrayList<Target>()
        val seen = detected.filter { it.confidence >= 0.35f && it.box.area > 0.0008f }
        // An eye on a face is not a subject of its own: whoever it belongs to is.
        val living = seen.filter { it.kind == SubjectKind.FACE || it.kind == SubjectKind.PERSON || it.kind == SubjectKind.ANIMAL }
        val good = seen.filterNot { s ->
            s.kind == SubjectKind.SALIENT && living.any {
                it.box.area > 2 * s.box.area && it.box.intersectionArea(s.box) > 0.9f * s.box.area
            }
        }
        val largestFace = good.filter { it.kind == SubjectKind.FACE }.maxOfOrNull { it.box.area } ?: 0f
        // Tiny faces next to a big one are passers-by.
        val faces = good.filter { it.kind == SubjectKind.FACE && it.box.area >= largestFace * 0.2f }
        for (f in faces) targets += faceTarget(f, good)
        if (faces.size > 1) {
            val all = targets.map { it.box }.reduce(Box::union)
            val heads = faces.map { it.box }.reduce(Box::union)
            targets.add(0, Target(all, heads.centerX, heads.centerY, SubjectKind.FACE, faces.size, 1.25f))
        }
        for (s in good) {
            if (s.kind == SubjectKind.FACE || (s.box.area > 0.85f && s !in living)) continue
            if (s.kind == SubjectKind.PERSON && faces.any { s.box.contains(it.box.centerX, it.box.centerY) }) continue
            val base = when (s.kind) {
                SubjectKind.PERSON, SubjectKind.ANIMAL -> 0.95f
                SubjectKind.FOOD -> 0.8f
                // Only a dedicated model reports these: it looked at the whole scene and chose.
                SubjectKind.SALIENT -> 0.9f
                else -> 0.6f
            }
            // Bigger and more central things are more likely to be what the user points at.
            val off = sqrt(sq(s.box.centerX - 0.5f) + sq(s.box.centerY - 0.5f))
            val prominence = 0.6f + 0.4f * min(1f, s.box.area / 0.08f) - 0.3f * off
            val focusY = if (s.kind == SubjectKind.PERSON) s.box.top + s.box.height * 0.2f else s.box.centerY
            targets += Target(s.box, s.box.centerX, focusY, s.kind, 1, base * s.confidence.coerceAtLeast(0.5f) * prominence)
        }
        if (seen.none { it.kind == SubjectKind.SALIENT }) saliency.mainRegion()?.let {
            targets += Target(it, it.centerX, it.centerY, SubjectKind.SALIENT, 1, if (targets.isEmpty()) 0.6f else 0.25f)
        }
        return targets.sortedByDescending { it.weight }.take(6)
    }

    private fun faceTarget(f: Subject, all: List<Subject>): Target {
        // The whole person when known, otherwise an estimate of head and shoulders.
        val person = all.filter { it.kind == SubjectKind.PERSON && it.box.contains(f.box.centerX, f.box.centerY) }
            .minByOrNull { it.box.area }?.box
        val bust = Box(
            f.box.left - f.box.width * 0.6f, f.box.top - f.box.height * 0.45f,
            f.box.right + f.box.width * 0.6f, f.box.bottom + f.box.height * 1.1f,
        ).clamped()
        // Do not demand the full body of somebody whose face is already large.
        val box = if (person != null && f.box.height < 0.12f) person.union(f.box) else bust
        // Close-up: the head with a little air.
        val head = Box(
            f.box.left - f.box.width * 0.3f, f.box.top - f.box.height * 0.4f,
            f.box.right + f.box.width * 0.3f, f.box.bottom + f.box.height * 0.3f,
        ).clamped()
        return Target(box, f.box.centerX, f.box.centerY, SubjectKind.FACE, 1, f.confidence, head)
    }

    private fun chosenTarget(s: Subject, detected: List<Subject>): Target {
        if (s.kind == SubjectKind.FACE) return faceTarget(s, detected)
        val face = if (s.kind != SubjectKind.PERSON) null
        else detected.filter { it.kind == SubjectKind.FACE && s.box.contains(it.box.centerX, it.box.centerY) }.maxByOrNull { it.box.area }
        val focusY = face?.box?.centerY ?: if (s.kind == SubjectKind.PERSON) s.box.top + s.box.height * 0.2f else s.box.centerY
        return Target(s.box, face?.box?.centerX ?: s.box.centerX, focusY, s.kind, 1, 1f)
    }

    private class Candidate(val box: Box, val target: Target?, val style: Style)

    private fun candidates(targets: List<Target>): List<Candidate> {
        val out = ArrayList<Candidate>()
        fun add(cx: Float, cy: Float, size: Float, t: Target?, style: Style) {
            val x = cx.coerceIn(size / 2, 1 - size / 2)
            val y = cy.coerceIn(size / 2, 1 - size / 2)
            out += Candidate(Box.centered(x, y, size), t, style)
        }
        var size = 1f
        while (size >= 1f / maxZoom) {
            if (targets.isEmpty()) {
                if (size >= 0.4f) for (gx in 0..4) for (gy in 0..4)
                    add(size / 2 + (1 - size) * gx / 4, size / 2 + (1 - size) * gy / 4, size, null, Style.CLASSIC)
            }
            for (t in targets) for (style in Style.entries) {
                if (style == Style.DETAIL && t.people > 1) continue
                val b = if (style == Style.DETAIL) t.tight else t.box
                // Skip sizes that cannot suit this style: they would only cost time.
                if (sqrt(b.area) / size !in 0.12f..1.6f && size < 0.99f) continue
                for (ax in ANCHORS_X) for (ay in ANCHORS_Y) add(t.focusX + (0.5f - ax) * size, t.focusY + (0.5f - ay) * size, size, t, style)
            }
            size *= 0.92f
        }
        return out
    }

    private fun score(c: Candidate, targets: List<Target>, saliency: SaliencyMap): Shot {
        val box = c.box
        val zoom = 1 / box.width

        // Interest kept versus frame spent, and clutter crossing the border.
        val total = saliency.total
        // In an empty scene interest is spread evenly, so the widest view wins.
        val kept = if (total <= saliency.values.size * 1e-4) box.area else (saliency.integral.sum(box) / total).toFloat()
        val density = min(1f, kept / box.area / 3f)
        val inner = Box.centered(box.centerX, box.centerY, box.width * 0.88f)
        val inside = saliency.integral.sum(inner)
        val border = saliency.integral.sum(box) - inside
        val borderDensity = border / (box.area - inner.area)
        val insideDensity = inside / inner.area
        val clean = if (insideDensity + borderDensity <= 0) 1f
        else (1 - borderDensity / (insideDensity + borderDensity)).toFloat()

        val zoomCost = 0.05f * ln(zoom) + 0.06f * max(0f, zoom - 4f)
        val t = c.target
        if (t == null) {
            val s = 0.5f * kept + 0.25f * density + 0.35f * clean - zoomCost
            return Shot(box, s, if (zoom < 1.15f) Reason.WIDE else Reason.CLEANER)
        }

        val fx = (t.focusX - box.left) / box.width
        val fy = (t.focusY - box.top) / box.height
        val thirdsX = min(abs(fx - 1 / 3f), abs(fx - 2 / 3f))
        val centerX = abs(fx - 0.5f)
        // Groups want symmetry, single subjects the thirds, details either; eyes always sit in the upper part.
        val dx = when {
            t.people > 1 -> centerX
            c.style == Style.DETAIL -> min(thirdsX, centerX)
            c.style == Style.SPACE -> thirdsX
            else -> min(thirdsX, centerX + 0.03f)
        }
        val idealY = when {
            t.kind == SubjectKind.FACE && c.style == Style.DETAIL -> abs(fy - 0.44f)
            t.kind == SubjectKind.FACE || t.kind == SubjectKind.PERSON -> abs(fy - 0.36f)
            c.style == Style.DETAIL -> abs(fy - 0.5f)
            else -> min(abs(fy - 2 / 3f), min(abs(fy - 0.5f) + 0.02f, abs(fy - 1 / 3f) + 0.02f))
        }
        val placement = exp(-(sq(dx) + sq(idealY)) / (2 * sq(0.08f)))

        val main = if (c.style == Style.DETAIL) t.tight else t.box
        // Long thin things touch the frame long before they fill its area: the longer side counts too.
        val share = max(sqrt(main.area / box.area), 0.82f * max(main.width, main.height) / box.width)
        val ideal = when (c.style) {
            Style.CLASSIC -> if (t.people > 1) 0.76f else if (t.kind == SubjectKind.FACE) 0.7f else 0.64f
            Style.DETAIL -> 0.86f
            Style.SPACE -> 0.3f
        }
        val size = exp(-sq(ln(share / ideal)) / (2 * sq(0.35f)))

        var cut = 0f
        for (other in targets) {
            val weight = if (other === t) 1f else 0.5f * other.weight
            val whole = if (other === t) main else other.box
            val visible = box.intersectionArea(whole) / max(1e-6f, whole.area)
            // Leaving something out is fine; slicing through it is not.
            cut += weight * if (other === t) (1 - visible) * 2f else if (visible in 0.08f..0.92f) 0.35f else 0f
        }
        // Subjects touching the edge feel cramped (unless the scene itself ends there).
        val margin = 0.03f * box.width
        var cramped = 0f
        if (main.left - box.left < margin && box.left > 0.01f) cramped += 0.15f
        if (box.right - main.right < margin && box.right < 0.99f) cramped += 0.15f
        if (main.top - box.top < margin && box.top > 0.01f) cramped += 0.15f

        val s = t.weight * (0.55f * placement + 0.55f * size + 0.3f) +
            0.15f * density + 0.2f * clean + (if (c.style == Style.DETAIL) 0f else 0.1f * kept) -
            cut - (if (c.style == Style.DETAIL) cramped / 3 else cramped) - zoomCost + c.style.bias
        val reason = when {
            t.people > 1 -> Reason.GROUP
            c.style == Style.DETAIL -> Reason.DETAIL
            c.style == Style.SPACE && zoom >= 1.1f -> Reason.SPACE
            t.kind == SubjectKind.FACE -> Reason.PORTRAIT
            zoom < 1.1f -> Reason.WIDE
            zoom > 2.2f -> Reason.CLOSER
            thirdsX < 0.05f -> Reason.THIRDS
            centerX < 0.05f -> Reason.CENTERED
            else -> Reason.CLEANER
        }
        return Shot(box, s, reason, Subject(t.box, t.kind, min(1f, t.weight)), t.focusX, t.focusY)
    }

    private fun sq(v: Float) = v * v

    private companion object {
        val ANCHORS_X = floatArrayOf(1 / 3f, 0.5f, 2 / 3f)
        val ANCHORS_Y = floatArrayOf(1 / 3f, 0.38f, 0.5f, 2 / 3f)
    }
}
