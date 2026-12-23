package com.kc.board.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember

/**
 * A hint that breathes between [from] and [to] a few times whenever [key] changes, then holds still at [rest].
 * An endless one redraws the board at full frame rate for as long as the player thinks, which is most of a game.
 * Read the value while drawing, not while composing, so that a beat repaints and nothing more.
 */
@Composable
internal fun restingPulse(key: Any?, from: Float, to: Float, rest: Float, beatMs: Int, beats: Int = PULSE_BEATS): State<Float> {
    val motion = LocalMotion.current
    val value = remember(key, motion) { Animatable(if (motion) from else rest) }
    LaunchedEffect(value) {
        if (!motion) return@LaunchedEffect
        repeat(beats) {
            value.animateTo(to, tween(beatMs, easing = FastOutSlowInEasing))
            value.animateTo(if (it == beats - 1) rest else from, tween(beatMs, easing = FastOutSlowInEasing))
        }
    }
    return value.asState()
}

/** Enough to be noticed when a turn begins; about ten seconds for the slowest hint. */
internal const val PULSE_BEATS = 5
