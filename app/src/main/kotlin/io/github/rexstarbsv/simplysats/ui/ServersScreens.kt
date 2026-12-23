// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import io.github.rexstarbsv.simplysats.core.model.FieldKind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import io.github.rexstarbsv.simplysats.core.electrum.ServerWhy
import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import io.github.rexstarbsv.simplysats.core.vm.ServerRow
import io.github.rexstarbsv.simplysats.core.vm.ServerTestState
import io.github.rexstarbsv.simplysats.core.vm.ServersAsk
import io.github.rexstarbsv.simplysats.core.vm.ServersState
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel

@Composable
fun serverProblemText(p: UserServer.Problem): String = when (p) {
    UserServer.Problem.NOT_AN_ADDRESS -> stringResource(R.string.servers_problem_address)
    UserServer.Problem.PLAIN_TCP_NEEDS_ONION -> stringResource(R.string.servers_problem_plain)
    UserServer.Problem.BAD_PIN -> stringResource(R.string.servers_problem_pin)
    UserServer.Problem.PIN_NEEDS_TLS -> stringResource(R.string.servers_problem_pin_tls)
    UserServer.Problem.DUPLICATE -> stringResource(R.string.servers_problem_duplicate)
    UserServer.Problem.TOO_MANY -> stringResource(R.string.servers_problem_many)
    UserServer.Problem.STORAGE_BUSY -> stringResource(R.string.error_storage_busy)
}

@Composable
fun serverTestText(r: ServerCheckResult): String = when (r) {
    is ServerCheckResult.Passed -> stringResource(R.string.servers_test_ok, r.height)
    is ServerCheckResult.Failed -> stringResource(when (r.why) {
        ServerWhy.OFFLINE -> R.string.servers_why_offline
        ServerWhy.NO_ROUTE -> R.string.servers_why_no_route
        ServerWhy.UNREACHABLE -> R.string.servers_why_unreachable
        ServerWhy.TIMEOUT -> R.string.servers_why_timeout
        ServerWhy.PIN_MISMATCH -> R.string.servers_why_pin
        ServerWhy.NOT_ELECTRUM -> R.string.servers_why_not_electrum
        ServerWhy.NO_CHAIN -> R.string.servers_why_no_chain
        ServerWhy.TIP_MISMATCH -> R.string.servers_why_tip
        ServerWhy.BEHIND -> R.string.servers_why_behind
        ServerWhy.HISTORY_FAILED -> R.string.servers_why_history
    })
}

/** The "Single source" badge Home shows while the minimum of independent sources is 1. */
@Composable
fun SingleSourceBadge(modifier: Modifier = Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small) {
        Text(
            stringResource(R.string.single_source_badge),
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

@Composable
fun ServersSection(vm: ServersViewModel) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    ServersBody(st, vm::setMinSources, vm::setOnlyMine, vm::editAddress, vm::editPin, vm::add, { id -> offMain { vm.test(id) } }, vm::remove, vm::confirm, vm::dismiss)
}

/** The servers part has something to say: a problem, a question, a typed value or a test result. Its row opens by itself and goes first. */
fun serversBusy(st: ServersState): Boolean =
    st.problem != null || st.ask == ServersAsk.ONLY_MINE || st.ask == ServersAsk.ONLY_MINE_NEEDS_ONE || st.address.isNotBlank() || st.pin.isNotBlank() || st.servers.any { it.test != null }

/** Minimum independent sources, then your own servers, with the questions each change asks first. */
@Composable
fun ServersBody(
    st: ServersState,
    onMin: (Int) -> Unit,
    onOnlyMine: (Boolean) -> Unit,
    onAddress: (String) -> Unit,
    onPin: (String) -> Unit,
    onAdd: () -> Unit,
    onTest: (String) -> Unit,
    onRemove: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val busy = serversBusy(st)
    FoldSection(
        stringResource(R.string.min_sources_title),
        stringResource(if (st.minSources == 1) R.string.min_sources_summary_one else R.string.min_sources_two),
        startOpen = st.minLocked || st.ask == ServersAsk.MIN_ONE, alert = st.minSources == 1,
    ) {
        Body(stringResource(R.string.min_sources_body))
        InfoCard {
            for ((n, label) in listOf(2 to R.string.min_sources_two, 1 to R.string.min_sources_one)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = st.minSources == n, onClick = { onMin(n) })
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        Muted(stringResource(R.string.min_sources_note))
    }
    if (st.minLocked) WarningCard(stringResource(R.string.min_sources_locked))

    FoldSection(
        stringResource(R.string.servers_title),
        when {
            st.servers.isEmpty() -> stringResource(R.string.fold_none)
            st.onlyMine -> stringResource(R.string.servers_summary_only, st.servers.size)
            else -> stringResource(R.string.servers_summary, st.servers.size)
        },
        startOpen = busy || st.ask == ServersAsk.ONLY_MINE || st.ask == ServersAsk.ONLY_MINE_NEEDS_ONE,
    ) {
        Body(stringResource(R.string.servers_body))
        for (row in st.servers) ServerRowView(row, onTest, onRemove)
        AppField(st.address, onAddress, stringResource(R.string.servers_address), Modifier.fillMaxWidth(),
            kind = FieldKind.ADDRESS, error = null)
        AppField(st.pin, onPin, stringResource(R.string.servers_pin), Modifier.fillMaxWidth(), mono = true, kind = FieldKind.ADDRESS,
            error = st.problem?.let { serverProblemText(it) })
        AppButton(stringResource(R.string.servers_add), onAdd, enabled = st.address.isNotBlank())
        Muted(stringResource(R.string.servers_note))
        InfoCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.servers_only_mine), style = MaterialTheme.typography.bodyLarge)
                    if (st.servers.isEmpty()) Muted(stringResource(R.string.servers_only_mine_note))
                }
                Switch(checked = st.onlyMine, onCheckedChange = onOnlyMine, enabled = st.servers.isNotEmpty() || st.onlyMine)
            }
        }
    }
    when (st.ask) {
        null -> {}
        ServersAsk.MIN_ONE -> AskDialog(R.string.min_sources_warn_title, stringResource(R.string.min_sources_warn), R.string.min_sources_confirm, onConfirm, onDismiss)
        ServersAsk.ONLY_MINE -> AskDialog(R.string.servers_only_title, stringResource(R.string.servers_only_warn), R.string.servers_only_confirm, onConfirm, onDismiss)
        ServersAsk.ONLY_MINE_NEEDS_ONE -> AskDialog(
            R.string.servers_only_one_title,
            stringResource(R.string.servers_only_one) + "\n\n" + stringResource(R.string.min_sources_warn) + "\n\n" + stringResource(R.string.servers_only_warn),
            R.string.servers_only_confirm_one, onConfirm, onDismiss,
        )
    }
}

@Composable
private fun AskDialog(title: Int, text: String, confirm: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { DialogColumn { Text(text) } },
        confirmButton = { QuietButton(stringResource(confirm), onConfirm) },
        dismissButton = { QuietButton(stringResource(R.string.cancel), onDismiss) },
    )
}

@Composable
private fun ServerRowView(row: ServerRow, onTest: (String) -> Unit, onRemove: (String) -> Unit) {
    InfoCard {
        Fact(
            row.display,
            stringResource(when {
                row.onion && !row.tls -> R.string.servers_row_onion
                row.pinned -> R.string.servers_row_pinned
                else -> R.string.servers_row_tls
            }),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(stringResource(R.string.servers_test), { onTest(row.id) }, enabled = row.test != ServerTestState.Testing)
            QuietButton(stringResource(R.string.servers_remove), { onRemove(row.id) })
        }
        when (val t = row.test) {
            null -> {}
            ServerTestState.Testing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.servers_testing))
            }
            is ServerTestState.Done ->
                if (t.result is ServerCheckResult.Failed) WarningCard(serverTestText(t.result)) else Body(serverTestText(t.result))
        }
    }
}

/** The tick of a spend checked by one source only: per spend, off every time. */
@Composable
fun OneSourceTick(ticked: Boolean, onTick: (Boolean) -> Unit) {
    WarningCard(stringResource(R.string.send_one_source) + "\n" + stringResource(R.string.send_one_source_body))
    TickRow(ticked, onTick, stringResource(R.string.send_one_source_tick))
}
