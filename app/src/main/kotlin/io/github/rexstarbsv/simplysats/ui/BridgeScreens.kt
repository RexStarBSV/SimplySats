// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import io.github.rexstarbsv.simplysats.core.model.FieldKind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe
import io.github.rexstarbsv.simplysats.core.bridge.BridgeUrl
import io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy
import io.github.rexstarbsv.simplysats.core.vm.BridgeState
import io.github.rexstarbsv.simplysats.core.vm.BridgeTest
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel

@Composable
fun bridgeProblemText(p: BridgeUrl.Problem): String = stringResource(when (p) {
    BridgeUrl.Problem.EMPTY -> R.string.bridge_problem_empty
    BridgeUrl.Problem.NO_SCHEME -> R.string.bridge_problem_no_scheme
    BridgeUrl.Problem.WRONG_SCHEME -> R.string.bridge_problem_wrong_scheme
    BridgeUrl.Problem.PLAIN_HTTP -> R.string.bridge_problem_plain_http
    BridgeUrl.Problem.NOT_A_PUBLIC_HOST -> R.string.bridge_problem_not_public
    BridgeUrl.Problem.BAD_ONION -> R.string.bridge_problem_bad_onion
    BridgeUrl.Problem.EXTRAS -> R.string.bridge_problem_extras
    BridgeUrl.Problem.OTHER -> R.string.bridge_problem_other
    BridgeUrl.Problem.STORAGE_BUSY -> R.string.error_storage_busy
})

@Composable
private fun bridgeWhyText(why: BridgeWhy, status: Int?): String = when (why) {
    BridgeWhy.OFFLINE -> stringResource(R.string.bridge_why_offline)
    BridgeWhy.NO_ROUTE -> stringResource(R.string.bridge_why_no_route)
    BridgeWhy.UNREACHABLE -> stringResource(R.string.bridge_why_unreachable)
    BridgeWhy.TIMEOUT -> stringResource(R.string.bridge_why_timeout)
    BridgeWhy.REFUSED -> stringResource(R.string.bridge_why_refused, status?.toString() ?: "?")
    BridgeWhy.TXID_MISMATCH -> stringResource(R.string.bridge_why_mismatch)
    BridgeWhy.BAD_ANSWER -> stringResource(R.string.bridge_why_bad_answer)
}

@Composable
fun bridgeTestText(p: BridgeProbe): String = when (p) {
    is BridgeProbe.Headers -> stringResource(R.string.bridge_test_headers, p.height.toString())
    BridgeProbe.BroadcastOnly -> stringResource(R.string.bridge_test_broadcast_only)
    is BridgeProbe.Failed -> bridgeWhyText(p.why, p.status)
}

/** The line a sent payment shows about the relay bridge (its detail line). */
@Composable
fun bridgeSendText(b: BridgeBroadcast): String = when (b) {
    is BridgeBroadcast.Accepted -> if (b.peers != null) stringResource(R.string.bridge_sent_peers, b.peers.toString()) else stringResource(R.string.bridge_sent)
    BridgeBroadcast.Charges -> stringResource(R.string.bridge_sent_charges)
    is BridgeBroadcast.Failed -> stringResource(R.string.bridge_sent_failed, bridgeWhyText(b.why, b.status))
}

/** The bridge part has something to say: a problem, a typed address or a test result. Its row opens by itself and goes first. */
fun bridgeBusy(st: BridgeState): Boolean = st.problem != null || st.field.isNotBlank() || st.test != BridgeTest.None

@Composable
fun BridgeSection(vm: BridgeViewModel) {
    val st = vm.observe()
    val offMain = rememberOffMain()
    BridgeBody(st, vm::edit, vm::add, { offMain { vm.test() } }, vm::remove)
}

@Composable
fun BridgeBody(st: BridgeState, onEdit: (String) -> Unit, onAdd: () -> Unit, onTest: () -> Unit, onRemove: () -> Unit) {
    FoldSection(
        stringResource(R.string.bridge_title),
        st.saved ?: stringResource(R.string.fold_none),
        startOpen = bridgeBusy(st),
    ) {
        Body(stringResource(R.string.bridge_body))
        st.saved?.let { InfoCard { Fact(stringResource(R.string.bridge_in_use), it) } }
        AppField(st.field, onEdit, stringResource(R.string.bridge_field), Modifier.fillMaxWidth(), kind = FieldKind.ADDRESS,
            error = st.problem?.let { bridgeProblemText(it) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(stringResource(R.string.bridge_add), onAdd, enabled = st.field.isNotBlank())
            QuietButton(stringResource(R.string.bridge_test), onTest, enabled = (st.field.isNotBlank() || st.saved != null) && st.test != BridgeTest.Testing)
            QuietButton(stringResource(R.string.bridge_remove), onRemove, enabled = st.saved != null)
        }
        when (val t = st.test) {
            BridgeTest.None -> {}
            BridgeTest.Testing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Muted(stringResource(R.string.bridge_testing))
            }
            is BridgeTest.Done -> if (t.probe is BridgeProbe.Failed) WarningCard(bridgeTestText(t.probe)) else InfoCard { Body(bridgeTestText(t.probe)) }
        }
        Muted(stringResource(R.string.bridge_note))
        SableNote()
    }
}

private const val SABLE_URL = "https://github.com/RexStarBSV/sable-relay"

/** The address is shown and copied, never opened: a browser would leave the app's Tor route. */
@Composable
private fun SableNote() {
    var copied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Body(stringResource(R.string.bridge_sable))
    Muted(SABLE_URL)
    QuietButton(stringResource(R.string.check_newer_copy), { AddressClipboard.copy(context, SABLE_URL, CopyKind.LINK); copied = true })
    if (copied) Muted(stringResource(R.string.check_newer_copied))
}
