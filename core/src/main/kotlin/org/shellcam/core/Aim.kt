package org.shellcam.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

enum class Direction { LEFT, RIGHT, UP, DOWN, HOLD }

sealed interface AimState {
    /** @property target the framing in current-frame coordinates. @property hold 0..1 progress towards the lock. */
    data class Aiming(val target: Box, val direction: Direction, val hold: Float) : AimState
    data class Locked(val zoom: Float) : AimState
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
        if (hold >= 1f) return AimState.Locked(max(1f, 1 / target.width)).also { finished = it }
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
