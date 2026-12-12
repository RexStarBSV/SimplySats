// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.net.NetworkState
import io.github.rexstarbsv.simplysats.core.startup.StartupColors
import io.github.rexstarbsv.simplysats.core.startup.StartupTimeline

/** The network state, re-read on every change. */
@Composable
fun NetworkSession.observe(): NetworkState {
    var current by remember(this) { mutableStateOf(state) }
    DisposableEffect(this) {
        current = state
        val off = subscribe { current = state }
        onDispose { off() }
    }
    return current
}

/** The one "Go online?" question every network action shares. [viaTor] false says the servers will see the phone's address. */
@Composable
fun GoOnlineDialog(viaTor: Boolean, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text(stringResource(R.string.go_online_title)) },
        text = { DialogColumn { Text(stringResource(if (viaTor) R.string.go_online_body else R.string.go_online_body_direct)) } },
        confirmButton = { QuietButton(stringResource(R.string.go_online_yes), onYes) },
        dismissButton = { QuietButton(stringResource(R.string.go_online_no), onNo) },
    )
}

/** On every screen while "Connect without Tor" is on, with the one tap back to Tor. */
@Composable
fun NonTorBanner(onBackToTor: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.banner_without_tor),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            QuietButton(stringResource(R.string.banner_back_to_tor), onBackToTor)
        }
    }
}

/** The panel for the time Tor needs after "Go online": the start-up icon and a message, with a way to stay offline. */
@Composable
fun TorStartingPanel(onStayOffline: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colors = StartupColors.of(dark)
    KeepScreenOn()
    Box(
        Modifier.fillMaxSize().background(colors.ground.opaque()).pointerInput(Unit) {},
    ) {
        CenteredScroll {
            StartupIcon(StartupTimeline.FINAL, colors, Modifier.size(96.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            Body(stringResource(R.string.boot_tor_starting))
            PinnedBottom { QuietButton(stringResource(R.string.online_tor_cancel), onStayOffline, Modifier.fillMaxWidth()) }
        }
    }
}

/** Network settings: where the app is now, the way to go online or offline, and the non-Tor switch with its warning. */
@Composable
fun NetworkModeSection(
    mode: NetworkMode,
    withoutTor: Boolean,
    onGoOnline: () -> Unit,
    onGoOffline: () -> Unit,
    onSetWithoutTor: (Boolean) -> Unit,
    askFirst: Boolean = false,
    onRetry: () -> Unit = {},
) {
    var asking by remember { mutableStateOf(askFirst) }
    InfoCard {
        Fact(
            stringResource(R.string.network_mode_label),
            stringResource(
                when (mode) {
                    NetworkMode.OFFLINE -> R.string.network_mode_offline
                    NetworkMode.ONLINE_TOR -> R.string.network_mode_tor
                    NetworkMode.ONLINE_DIRECT -> R.string.network_mode_direct
                },
            ),
        )
    }
    // Use the un-timed problem: this screen is opened to diagnose and retry, so it must not blank out after 5 s.
    val problem = LocalTorProblemRaw.current
    val failed = mode == NetworkMode.ONLINE_TOR && problem != null
    if (mode == NetworkMode.ONLINE_TOR) torProblemText(problem)?.let { ErrorText(it) }
    PinnedBottom {
        if (failed) AppButton(stringResource(R.string.retry), onRetry, Modifier.fillMaxWidth())
        if (mode == NetworkMode.OFFLINE) AppButton(stringResource(R.string.go_online), onGoOnline, Modifier.fillMaxWidth())
        else QuietButton(stringResource(R.string.go_offline), onGoOffline, Modifier.fillMaxWidth())
    }
    Muted(stringResource(R.string.network_offline_note))
    InfoCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.network_without_tor), style = MaterialTheme.typography.bodyLarge)
                Muted(stringResource(R.string.network_without_tor_note))
            }
            Switch(checked = withoutTor, onCheckedChange = { on -> if (on) asking = true else onSetWithoutTor(false) })
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.without_tor_title)) },
            text = { DialogColumn { Text(stringResource(R.string.without_tor_warning)) } },
            confirmButton = { QuietButton(stringResource(R.string.without_tor_confirm), { asking = false; onSetWithoutTor(true) }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { asking = false }) },
        )
    }
}
