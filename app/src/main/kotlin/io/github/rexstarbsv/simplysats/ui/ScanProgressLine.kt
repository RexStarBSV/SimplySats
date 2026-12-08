// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.vm.ANNOUNCE_EVERY_MS
import io.github.rexstarbsv.simplysats.core.vm.ScanUi
import io.github.rexstarbsv.simplysats.core.vm.cancellable

/** The plain line for a progress state, or null when there is nothing to say. */
@Composable
fun scanUiText(ui: ScanUi): String? = when (ui) {
    ScanUi.Idle -> null
    is ScanUi.Determinate -> stringResource(R.string.progress_reading_of, ui.read, ui.total)
    is ScanUi.Indeterminate ->
        if (ui.read > 0) stringResource(R.string.progress_reading, ui.read, ui.elapsedSeconds) else stringResource(R.string.progress_working, ui.elapsedSeconds)
    is ScanUi.LongRead -> stringResource(R.string.progress_long_read, ui.megabytes, ui.server)
    is ScanUi.Stalled -> stringResource(R.string.progress_waiting, ui.seconds)
    ScanUi.Cancelled -> stringResource(R.string.progress_cancelled)
    ScanUi.Done -> stringResource(R.string.done)
    is ScanUi.Partial -> null
}

private fun setAsideOf(ui: ScanUi): Int = when (ui) {
    is ScanUi.Determinate -> ui.setAside
    is ScanUi.Indeterminate -> ui.setAside
    is ScanUi.LongRead -> ui.setAside
    is ScanUi.Stalled -> ui.setAside
    is ScanUi.Partial -> ui.setAside
    else -> 0
}

/**
 * The progress of a scan, a restore, a sweep scan or a long read, shown once it has run three seconds: a bar (filled when the total
 * is known, moving when not, still when the system's animations are off), one plain line, the set-aside count with a link to its list,
 * and Cancel while cancelling is safe. The line wraps at any font size; a screen reader hears it at most every ten seconds.
 * Nothing here touches the network.
 */
@Composable
fun ScanProgressLine(ui: ScanUi, nowMillis: Long, onCancel: () -> Unit, onShowList: () -> Unit, modifier: Modifier = Modifier) {
    if (ui == ScanUi.Idle) return
    val text = scanUiText(ui)
    val animated = rememberAnimationsOn()
    val bucket = nowMillis / ANNOUNCE_EVERY_MS      // changes with the line and then at most once a minute: see below
    val announced = remember(bucket / 6, ui::class) { text.orEmpty() }
    val setAside = setAsideOf(ui)
    Column(
        modifier.fillMaxWidth().padding(vertical = 4.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = announced
        },
    ) {
        if (ui.cancellable) {
            when {
                ui is ScanUi.Determinate -> LinearProgressIndicator(progress = { ui.read.toFloat() / ui.total }, modifier = Modifier.fillMaxWidth())
                animated -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else -> LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
            }
        }
        text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
        if (setAside > 0) QuietButton(stringResource(R.string.progress_set_aside_link, setAside), onShowList)
        if (ui.cancellable) QuietButton(stringResource(R.string.cancel), onCancel)
    }
}
