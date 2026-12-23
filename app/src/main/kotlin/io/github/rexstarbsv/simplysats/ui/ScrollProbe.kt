// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.util.Log
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity

/** Set by the debug gallery only: every scrolling part then logs how far it can scroll, in dp, so the list of screens that scroll is measured, not guessed. */
object ScrollProbe {
    @Volatile @JvmField var on: Boolean = false
}

/** A scroll state that, while [ScrollProbe.on], logs its range in dp under the tag SCROLLPROBE. */
@Composable
fun rememberProbedScroll(kind: String): ScrollState {
    val state = rememberScrollState()
    if (ScrollProbe.on) {
        val density = LocalDensity.current.density
        LaunchedEffect(state) {
            snapshotFlow { state.maxValue }.collect { Log.i("SCROLLPROBE", "$kind ${"%.0f".format(it / density)}") }
        }
    }
    return state
}
