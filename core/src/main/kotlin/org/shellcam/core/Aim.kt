package org.shellcam.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

enum class Direction { LEFT, RIGHT, UP, DOWN, HOLD }

sealed interface AimState {
    /** @property target the framing in current-frame coordinates. @property hold 0..1 progress towards the lock. */
    data class Aiming(val target: Box, val direction: Direction, val hold: Float) : AimState
    /** On target. @property target the framing in the current frame; [zoom] fills the picture with it. */
    data class Locked(val target: Box) : AimState {
        val zoom get() = max(1f, 1 / target.width)
    }
    data object Lost : AimState
}

/** One coaching round: from the scan until the camera is on target (or the scene is gone). */
class AimSession(
    reference: LumaFrame,
    val shot: Shot,
    private val tolerance: Float = 0.035f,
    private val holdMillis: Long = 450,
    private val lostMillis: Long = 1500,
) {
    private val tracker = SceneTracker(reference)
    private var onTargetSince = -1L
    private var lastSeen = -1L
    private var target = shot.box
    private var finished: AimState? = null

    fun update(frame: LumaFrame, nowMillis: Long): AimState {
        finished?.let { return it }
        if (lastSeen < 0) lastSeen = nowMillis
        val pose = tracker.track(frame)
        if (pose == null) {
            onTargetSince = -1
            if (nowMillis - lastSeen > lostMillis) return AimState.Lost.also { finished = it }
            return AimState.Aiming(target, direction(target), 0f)
        }
        lastSeen = nowMillis
        target = pose.map(shot.box)
        val dx = target.centerX - 0.5f
        val dy = target.centerY - 0.5f
        // Hysteresis: hand shake must not reset the lock.
        val limit = if (onTargetSince >= 0) tolerance * 1.7f else tolerance
        if (sqrt(dx * dx + dy * dy) > limit) {
            onTargetSince = -1
            return AimState.Aiming(target, direction(target), 0f)
        }
        if (onTargetSince < 0) onTargetSince = nowMillis
        val hold = (nowMillis - onTargetSince) / holdMillis.toFloat()
        if (hold >= 1f) return AimState.Locked(target).also { finished = it }
        return AimState.Aiming(target, Direction.HOLD, hold)
    }

    private fun direction(t: Box): Direction {
        val dx = t.centerX - 0.5f
        val dy = t.centerY - 0.5f
        return when {
            abs(dx) >= abs(dy) -> if (dx > 0) Direction.RIGHT else Direction.LEFT
            else -> if (dy > 0) Direction.DOWN else Direction.UP
        }
    }
}

/** A zoom change made gradually, the way a hand would turn a lens ring. */
object Glide {
    /** How long it takes, in milliseconds: longer for bigger jumps. */
    fun duration(from: Float, to: Float): Long {
        val jump = abs(ln(to / from))
        return if (jump < 0.01f) 0 else (300 + 320 * jump).toLong().coerceAtMost(900)
    }

    /** The zoom ratio after the share [t] of the way: soft start and stop, even steps to the eye. */
    fun at(from: Float, to: Float, t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return from * (to / from).pow(x * x * (3 - 2 * x))
    }
}

/**
 * A far target is approached in two steps: hand shake that is invisible at 1x would ruin the framing at 6x.
 * After the first lock the lens zooms by [factor], and aiming goes on around [box] in the closer view.
 */
data class Approach(val factor: Float, val box: Box) {
    companion object {
        private const val DIRECT = 2.2f
        private const val SHARE = 0.62f

        /** Null when a single zoom is precise enough. */
        fun plan(target: Box): Approach? {
            if (1 / target.width <= DIRECT) return null
            val f = SHARE / target.width
            fun near(v: Float) = 0.5f + (v - 0.5f) * f
            return Approach(f, Box(near(target.left), near(target.top), near(target.right), near(target.bottom)))
        }
    }
}
