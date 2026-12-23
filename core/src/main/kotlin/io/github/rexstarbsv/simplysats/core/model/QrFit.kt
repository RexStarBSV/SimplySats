// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/**
 * How big a QR code may be drawn. A screen with a code keeps its main button pinned at the bottom, and the code shrinks
 * to the room that is left, but never below [MIN_FRACTION] (40 percent) of the full width: under that a camera does not
 * read it from arm's length. When even that does not fit, the screen scrolls above the pinned button.
 */
object QrFit {
    const val MIN_FRACTION = 0.4f

    /** The least side [within] gives, so a code is never drawn at nothing. */
    const val MIN_SIDE = 48f

    /** The side to draw: the [available] room, held between 40 percent of [full] and [full] itself. */
    fun side(full: Float, available: Float): Float = available.coerceIn(full * MIN_FRACTION, full)

    /** The side that always fits: the [available] room up to [full], never negative. A screen squeezed for height gets a smaller code, never one drawn over its neighbours. */
    fun within(full: Float, available: Float): Float = minOf(full, available.coerceAtLeast(MIN_SIDE))
}
