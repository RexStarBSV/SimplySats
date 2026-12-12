// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/** Whether the Vibration setting is on. Provided by the app root from the settings. */
val LocalHapticsOn = staticCompositionLocalOf { true }

/** The kinds of tap the app gives. */
enum class Tap { Press, Confirm, Reject, Tick }

/** A function that gives a tap through the view (no permission needed; the system's own touch-feedback setting still applies). */
@Composable
fun rememberHaptic(): (Tap) -> Unit {
    val view = LocalView.current
    val on = LocalHapticsOn.current
    return remember(view, on) {
        { tap: Tap ->
            if (on) {
                val code = when (tap) {
                    Tap.Press -> HapticFeedbackConstants.LONG_PRESS
                    Tap.Confirm -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
                    Tap.Reject -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
                    Tap.Tick -> HapticFeedbackConstants.CLOCK_TICK
                }
                view.performHapticFeedback(code)
            }
        }
    }
}
