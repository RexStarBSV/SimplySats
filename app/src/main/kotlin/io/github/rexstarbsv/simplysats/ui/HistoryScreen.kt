// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.HistoryRow
import io.github.rexstarbsv.simplysats.app.AndroidExplorerStore
import io.github.rexstarbsv.simplysats.app.TorBrowserOpener
import androidx.compose.ui.platform.LocalContext
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel
import io.github.rexstarbsv.simplysats.core.vm.HistoryViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

@Composable
fun HistoryScreen(vm: HistoryViewModel, onBack: () -> Unit, onCopy: (String) -> Unit, addressBook: AddressBookViewModel? = null) {
    val st = vm.observe()
    ObserveFiat()
    val locale = currentLocale()
    val groups = vm.groups()
    val notes = addressBook?.observe()?.notes?.associate { it.txid to it.note } ?: emptyMap()
    ScreenScaffold(stringResource(R.string.history), onBack, scroll = false) {
        val balance = vm.balance
        if (balance == null) {
            Text(
                stringResource(R.string.balance_unavailable),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            HistoryUnavailableNote(onRetry = { vm.retryHistory() })
            return@ScreenScaffold
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            QuietButton(unitName(st.unit), { vm.toggleUnit() })
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    Amounts.formatShown(balance, st.unit, currentLocale()),
                    style = MaterialTheme.typography.headlineLarge.copy(fontSize = 28.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                FiatFigureText(vm.fiatBalance(locale), align = TextAlign.End)
                Muted(stringResource(R.string.history_proven_balance))
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            for (g in groups) {
                item(key = "d" + g.date) {
                    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            if (g.isToday) stringResource(R.string.today) else formatDate(g.date, currentLocale()),
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                items(g.rows, key = { it.txid }) { row -> HistoryRowView(row, st.unit, vm.fiatRow(row, locale), notes[row.txid]) { vm.select(row) } }
            }
            if (!st.allLoaded) item { LaunchedEffect(st.rows.size) { vm.loadMore() }; Box(Modifier.padding(8.dp)) {} }
        }
    }
    st.selected?.let { row ->
        AlertDialog(
            onDismissRequest = { vm.dismiss() },
            title = { Text(stringResource(R.string.tx_title)) },
            text = {
                DialogColumn {
                    Fact(stringResource(R.string.tx_id), row.txid, mono = true)
                    Fact(stringResource(R.string.tx_height), row.height?.let { Amounts.groupShown(it.toLong(), currentLocale()) } ?: stringResource(R.string.tx_no_height))
                    Fact(stringResource(R.string.tx_proof), proofLabel(row.state))
                    Fact(stringResource(R.string.tx_time), formatDateTime(row.timeMillis, currentLocale()))
                    if (addressBook != null) {
                        var draft by remember(row.txid) { mutableStateOf(notes[row.txid] ?: "") }
                        var saved by remember(row.txid) { mutableStateOf(false) }
                        AppField(
                            draft, { draft = it.take(BackupFormat.MAX_NOTE); saved = false },
                            stringResource(R.string.history_note_field), singleLine = false,
                        )
                        QuietButton(stringResource(R.string.save), { if (addressBook.setNote(row.txid, draft.trim())) saved = true })
                        if (saved) Muted(stringResource(R.string.history_note_saved))
                    }
                    val context = LocalContext.current
                    val explorer = remember { AndroidExplorerStore.settings(context) }
                    val link = explorer.linkFor(row.txid)
                    var opened by remember(row.txid) { mutableStateOf<TorBrowserOpener.Result?>(null) }
                    if (link != null) {
                        QuietButton(stringResource(R.string.explorer_open), { opened = TorBrowserOpener.open(context, link) })
                        if (opened != null && opened != TorBrowserOpener.Result.OPENED) {
                            Muted(stringResource(if (opened == TorBrowserOpener.Result.UNCONFIRMED) R.string.explorer_unconfirmed else R.string.explorer_no_tor))
                            Fact(stringResource(R.string.explorer_address), link, mono = true)
                            QuietButton(stringResource(R.string.explorer_copy_address), { onCopy(link); vm.markCopied() })
                        }
                    }
                    if (st.copied) Muted(stringResource(R.string.copied))
                }
            },
            confirmButton = { QuietButton(stringResource(R.string.copy_txid), { onCopy(row.txid); vm.markCopied() }) },
            dismissButton = { QuietButton(stringResource(R.string.close), { vm.dismiss() }) },
        )
    }
}

@Composable
private fun HistoryRowView(row: HistoryRow, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit, fiat: FiatLine?, note: String?, onClick: () -> Unit) {
    val weight = if (row.seen) FontWeight.Normal else FontWeight.Bold
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(formatTime(row.timeMillis, currentLocale()), fontWeight = weight, color = MaterialTheme.colorScheme.onBackground)
            Text(proofLabel(row.state), style = MaterialTheme.typography.bodyMedium, color = stateColor(row.state))
            if (note != null) Muted(note)
        }
        val positive = row.delta > 0
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.End) {
            Text(
                (if (positive) "+" else "") + Amounts.formatShown(row.delta, unit, currentLocale()),
                fontFamily = FontFamily.Monospace,
                fontWeight = weight,
                color = if (positive) LocalSatsColors.current.positive else MaterialTheme.colorScheme.error,
            )
            FiatFigureText(fiat, align = TextAlign.End)
        }
    }
}
