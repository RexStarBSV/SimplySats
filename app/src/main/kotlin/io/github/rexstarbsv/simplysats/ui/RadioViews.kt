// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.radio.Radio
import kotlinx.coroutines.delay

@Composable
private fun radioLine(r: Radio): String = stringResource(
    when (r) {
        Radio.MOBILE -> R.string.radio_on_mobile
        Radio.WIFI -> R.string.radio_on_wifi
        Radio.BLUETOOTH -> R.string.radio_on_bluetooth
        Radio.NFC -> R.string.radio_on_nfc
    },
)

/** Which radios are on, or that all are off. The app never switches one: this only tells. */
@Composable
fun RadioStatus(on: List<Radio>) {
    if (on.isEmpty()) {
        Muted(stringResource(R.string.radio_all_off))
    } else {
        on.forEach { WarningCard(radioLine(it)) }
    }
}

/** Over the words screens while a radio is on: nothing of the words is drawn, and nothing can be pressed. */
@Composable
fun RadioCover(on: List<Radio>) {
    Heading(stringResource(R.string.radio_cover_title))
    Body(stringResource(R.string.radio_cover_body))
    RadioStatus(on)
}

/** Calls [tick] about twice a second while it is on screen. */
@Composable
fun RadioTicker(tick: () -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            tick()
            delay(500)
        }
    }
}
