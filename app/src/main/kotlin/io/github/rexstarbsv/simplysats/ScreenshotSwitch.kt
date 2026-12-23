// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

/**
 * The one way FLAG_SECURE is left off, for device checks and README panels: a debug build started with the intent extra [EXTRA]
 * set to true, until that task is closed (swipe it from Recents): the extra stays in the task's base intent across rotation, process death and a relaunch from the launcher. Off by default. A release build never reads it and never lifts it, whatever the intent says.
 */
internal object ScreenshotSwitch {
    const val EXTRA = "io.github.rexstarbsv.simplysats.ALLOW_SCREENSHOTS"
}
