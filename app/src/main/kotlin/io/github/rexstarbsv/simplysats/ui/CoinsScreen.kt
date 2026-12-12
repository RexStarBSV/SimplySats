// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.vm.CoinLine
import io.github.rexstarbsv.simplysats.core.vm.CoinsViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

/**
 * The current wallet's coins, each with a switch that freezes it (keeps it out of this wallet's spends) or unfreezes it. A
 * frozen coin still belongs to the user and still counts in the balance; it is only never chosen to pay. The frozen choices
 * are kept per wallet and travel in the backup. When the frozen set cannot be read, the screen says so and the switches are
 * off: a set that cannot be trusted is never changed, and the spend side stays safe on its own.
 */
@Composable
fun CoinsScreen(vm: CoinsViewModel, onBack: () -> Unit) {
    val st = vm.observe()
    val haptic = rememberHaptic()

    ScreenScaffold(
        stringResource(R.string.more_coins),
        onBack,
        scroll = false,
        actions = {
            OutlinedButton(
                onClick = { vm.toggleUnit() },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = LocalSatsColors.current.onBrand),
            ) { Text(unitName(st.unit)) }
        },
    ) {
        if (st.unavailable) {
            Body(stringResource(R.string.coins_unavailable))
            return@ScreenScaffold
        }
        if (st.frozenUnread) WarningCard(stringResource(R.string.coins_frozen_unread))
        if (st.frozenSats > 0) Muted(stringResource(R.string.coins_frozen_total, amountWithUnit(st.frozenSats, st.unit)))
        if (st.coins.isEmpty()) {
            Body(stringResource(R.string.coins_empty))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(st.coins, key = { it.txid + ":" + it.vout }) { line ->
                    CoinRowView(line, st.unit, enabled = !st.frozenUnread) { on ->
                        val ok = if (on) vm.freeze(line) else vm.unfreeze(line)
                        haptic(if (ok) Tap.Confirm else Tap.Reject)
                    }
                    Divider()
                }
            }
            if (st.coins.any { it.ordinal }) Muted(stringResource(R.string.coins_ordinal_note))
        }
        Muted(stringResource(R.string.coins_note))
    }
}

@Composable
private fun CoinRowView(line: CoinLine, unit: io.github.rexstarbsv.simplysats.core.model.AmountUnit, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                amountWithUnit(line.sats, unit),
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                if (line.ordinal) stringResource(R.string.coins_ordinal) else coinStateLabel(line),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(line.txid.take(8) + ":" + line.vout, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // An ordinal coin is kept out of spends by the wallet itself: shown view-only, with no freeze switch to change.
        if (line.ordinal) Muted(stringResource(R.string.coins_view_only))
        else Switch(checked = line.frozen, onCheckedChange = onToggle, enabled = enabled)
    }
}

@Composable
private fun coinStateLabel(line: CoinLine): String = when {
    line.held -> stringResource(R.string.coins_state_held)
    line.state == CoinState.IMMATURE -> stringResource(R.string.state_immature)
    line.state == CoinState.REPORTED -> stringResource(R.string.state_reported)
    else -> stringResource(R.string.state_proven)
}
