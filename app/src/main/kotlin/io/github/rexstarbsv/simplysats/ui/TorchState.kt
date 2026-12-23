// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

/** The light button on a scan screen: shown only when the camera has a flash unit, always starts off, remembers nothing. */
object TorchState {
    fun visible(hasFlashUnit: Boolean): Boolean = hasFlashUnit

    fun toggled(on: Boolean): Boolean = !on

    /** Where the light goes when the screen is left, backgrounded or locked. */
    fun afterLeaving(@Suppress("UNUSED_PARAMETER") on: Boolean): Boolean = false

    /** True when the label should read "Light off" (the tap turns the light off). */
    fun offersTurnOff(on: Boolean): Boolean = on
}
