// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.ProofState
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.vm.AddressTab
import io.github.rexstarbsv.simplysats.core.vm.AddressesState
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.SecondCheckPhase
import io.github.rexstarbsv.simplysats.core.vm.XpubViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

@Composable
fun Segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            androidx.compose.material3.Surface(
                modifier = Modifier.weight(1f).clickable { onSelect(i) },
                shape = RoundedCornerShape(20.dp),
                color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            ) {
                Text(
                    label,
                    Modifier.padding(vertical = 8.dp),
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun AddressesScreen(vm: AddressesViewModel, unit: AmountUnit, onBack: () -> Unit, onOpen: (AddressEntry) -> Unit) {
    val st = vm.observe()
    ObserveFiat()
    val rows = vm.rows()
    ScreenScaffold(
        stringResource(R.string.more_addresses), onBack, scroll = false,
        actions = {
            Text(stringResource(R.string.show_gap), color = LocalSatsColors.current.onBrand)
            Switch(checked = st.showGap, onCheckedChange = { vm.toggleGap() }, modifier = Modifier.padding(horizontal = 8.dp))
        },
    ) {
        if (vm.historyUnavailable) {
            HistoryUnavailableNote(onRetry = { vm.retryHistory() })
            return@ScreenScaffold
        }
        AppField(st.query, { vm.setQuery(it) }, stringResource(R.string.search))
        Segmented(
            listOf(R.string.tab_receive, R.string.tab_change, R.string.tab_unspent).map { stringResource(it) },
            st.tab.ordinal,
        ) { vm.setTab(AddressTab.values()[it]) }
        QuietButton(stringResource(R.string.second_check_action), { vm.startSecondCheck() })
        if (st.showGap) {
            val g = vm.gap
            InfoCard {
                Text(stringResource(R.string.gap_title), color = MaterialTheme.colorScheme.onSurface)
                Muted(stringResource(R.string.gap_numbers, g.unusedOut, g.remaining, g.limit))
                if (g.warn) Text(stringResource(R.string.gap_warn, g.remaining), color = LocalSatsColors.current.warning)
                if (g.stopped) Text(stringResource(R.string.guard_body), color = LocalSatsColors.current.warning)
                if (g.mayHaveBeenUsed) Text(stringResource(R.string.gap_may_be_used), color = LocalSatsColors.current.warning)
            }
        }
        SecondCheckDialogs(vm, st, unit)
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.chain.index * 10_000 + it.index }) { a ->
                val ink = if (a.isGap) LocalSatsColors.current.muted else MaterialTheme.colorScheme.onBackground
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(a) }.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(a.pathLabel, fontFamily = FontFamily.Monospace, color = ink)
                    Column(Modifier.weight(1f)) {
                        Text(shortAddress(a.address), fontFamily = FontFamily.Monospace, color = ink)
                        Text(proofLabel(a.state), style = MaterialTheme.typography.bodyMedium, color = stateColor(a.state))
                    }
                    if (st.tab == AddressTab.UNSPENT) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(amountWithUnit(a.balance, unit), color = ink)
                            FiatBeside(a.balance, Modifier.widthIn(max = 150.dp), androidx.compose.ui.text.style.TextAlign.End)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecondCheckDialogs(vm: AddressesViewModel, st: AddressesState, unit: AmountUnit) {
    val offMain = rememberOffMain()
    when (st.checkPhase) {
        SecondCheckPhase.IDLE -> Unit
        SecondCheckPhase.EXPLAIN -> AlertDialog(
            onDismissRequest = { vm.closeSecondCheck() },
            title = { Text(stringResource(R.string.second_check_title)) },
            text = {
                DialogColumn {
                    Body(stringResource(R.string.second_check_what))
                    WarningCard(stringResource(R.string.second_check_cost))
                    Muted(stringResource(R.string.second_check_offline))
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.second_check_go), { offMain { vm.confirmSecondCheck() } }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.closeSecondCheck() }) },
        )
        SecondCheckPhase.WORKING -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.second_check_title)) },
            text = { DialogColumn { Body(stringResource(R.string.second_check_working)) } },
            confirmButton = {},
        )
        SecondCheckPhase.DONE -> AlertDialog(
            onDismissRequest = { vm.closeSecondCheck() },
            title = { Text(stringResource(R.string.second_check_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val o = st.checkOutcome) {
                        is SecondSourceOutcome.Checked -> {
                            val spent = o.rows.count { it.verdict == CoinVerdict.SPENT }
                            val unknown = o.rows.count { it.verdict == CoinVerdict.UNKNOWN }
                            Body(stringResource(R.string.second_check_summary, o.rows.size - spent - unknown, spent, unknown))
                            if (spent > 0) WarningCard(stringResource(R.string.second_check_spent_note))
                            o.rows.forEach { r ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(shortAddress(r.address), fontFamily = FontFamily.Monospace)
                                        Muted(amountWithUnit(r.sats, unit))
                                    }
                                    Text(
                                        stringResource(
                                            when (r.verdict) {
                                                CoinVerdict.STILL_UNSPENT -> R.string.second_verdict_unspent
                                                CoinVerdict.SPENT -> R.string.second_verdict_spent
                                                CoinVerdict.UNKNOWN -> R.string.second_verdict_unknown
                                            },
                                        ),
                                        color = when (r.verdict) {
                                            CoinVerdict.STILL_UNSPENT -> LocalSatsColors.current.positive
                                            CoinVerdict.SPENT -> MaterialTheme.colorScheme.error
                                            CoinVerdict.UNKNOWN -> LocalSatsColors.current.warning
                                        },
                                    )
                                }
                            }
                        }
                        SecondSourceOutcome.NoCoins -> Body(stringResource(R.string.second_check_none))
                        else -> Body(stringResource(R.string.second_check_cannot))
                    }
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.close), { vm.closeSecondCheck() }) },
        )
    }
}

@Composable
fun stateColor(s: ProofState) = when (s) {
    ProofState.PROVEN -> LocalSatsColors.current.positive
    ProofState.REPORTED -> LocalSatsColors.current.warning
    ProofState.IMMATURE -> LocalSatsColors.current.warning
    ProofState.UNUSED -> LocalSatsColors.current.muted
}

@Composable
fun AddressScreen(entry: AddressEntry?, onBack: () -> Unit, onCopy: (String) -> Unit, onPrint: () -> Unit, savePdf: @Composable () -> Unit = {}) {
    ScreenScaffold(stringResource(R.string.address_title), onBack) {
        if (entry == null) return@ScreenScaffold
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.address, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
            FitQr(entry.address, max = 240.dp, below = 96.dp)
            SealLine(entry.seal, 40.dp, subject = entry.address)
            Text(proofLabel(entry.state) + "  " + entry.pathLabel, color = stateColor(entry.state))
            QuietButton(stringResource(R.string.address_print), onPrint)
            savePdf()
        }
        PinnedBottom { AppButton(stringResource(R.string.copy), { onCopy(entry.address) }, Modifier.fillMaxWidth()) }
    }
}

@Composable
fun XpubScreen(vm: XpubViewModel, onBack: () -> Unit, onCopy: (String) -> Unit) {
    val st = vm.observe()
    ScreenScaffold(stringResource(R.string.more_xpub), onBack) {
        WarningCard(stringResource(R.string.xpub_warning))
        if (!st.acknowledged) {
            PinnedBottom { AppButton(stringResource(R.string.xpub_understand), { vm.acknowledge() }, Modifier.fillMaxWidth()) }
            return@ScreenScaffold
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(vm.xpub, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onBackground)
            FitQr(vm.xpub, max = 260.dp, below = 96.dp)
            Muted(stringResource(R.string.xpub_seal_hint))
            SealLine(vm.wallet.seal, 40.dp)
            if (st.copied) Muted(stringResource(R.string.copied))
        }
        PinnedBottom { AppButton(stringResource(R.string.copy), { vm.requestCopy() }, Modifier.fillMaxWidth()) }
    }
    if (st.confirmingCopy) {
        AlertDialog(
            onDismissRequest = { vm.cancelCopy() },
            title = { Text(stringResource(R.string.xpub_copy_title)) },
            text = { DialogColumn { Text(stringResource(R.string.xpub_copy_body)) } },
            confirmButton = { QuietButton(stringResource(R.string.xpub_copy_yes), { vm.confirmCopy()?.let(onCopy) }) },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.cancelCopy() }) },
        )
    }
}
