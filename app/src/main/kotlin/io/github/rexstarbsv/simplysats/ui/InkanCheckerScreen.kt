// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.check.CheckProblem
import io.github.rexstarbsv.simplysats.core.check.CheckResult
import io.github.rexstarbsv.simplysats.core.check.CheckerText
import io.github.rexstarbsv.simplysats.core.check.InkanChecker
import io.github.rexstarbsv.simplysats.core.check.Rejection
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.vm.CheckMode
import io.github.rexstarbsv.simplysats.core.vm.InkanCheckerViewModel

/** Compares a seal on paper, or on another screen, with the one the app computes from what is typed. Nothing is kept or sent. */
@Composable
fun InkanCheckerScreen(vm: InkanCheckerViewModel, onBack: () -> Unit) {
    val st = vm.observe()
    ScreenScaffold(stringResource(R.string.more_inkan_checker), onBack) {
        Muted(stringResource(R.string.checker_explainer))
        CheckResultCard(st.result, st.mode)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeChoice(R.string.checker_mode_any, st.mode == CheckMode.ANY, Modifier.weight(1f)) { vm.setMode(CheckMode.ANY) }
            ModeChoice(R.string.checker_mode_sheet, st.mode == CheckMode.SHEET, Modifier.weight(1f)) { vm.setMode(CheckMode.SHEET) }
        }
        when (st.mode) {
            CheckMode.ANY -> AnyFields(vm, st.kind, st.otherKind, st.data, st.hex)
            CheckMode.SHEET -> {
                AppField(st.printId, { vm.setPrintId(it) }, stringResource(R.string.checker_print_id), mono = true, kind = FieldKind.CHECKED)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppField(st.page, { vm.setPage(it) }, stringResource(R.string.checker_page), Modifier.weight(1f), mono = true, kind = FieldKind.CHECKED)
                    AppField(st.pages, { vm.setPages(it) }, stringResource(R.string.checker_pages), Modifier.weight(1f), mono = true, kind = FieldKind.CHECKED)
                }
                AppField(st.wallet, { vm.setWallet(it) }, stringResource(R.string.checker_wallet), mono = true, kind = FieldKind.CHECKED)
                Muted(stringResource(R.string.checker_wallet_help))
                PinnedBottom { AppButton(stringResource(R.string.checker_this_wallet), { vm.useThisWallet() }, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun ModeChoice(label: Int, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    Row(modifier.clickable(onClick = onPick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onPick)
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun AnyFields(vm: InkanCheckerViewModel, kind: String?, otherKind: String, data: String, hex: Boolean) {
    var picking by remember { mutableStateOf(false) }
    val dataFocus = rememberFieldFocus(true)
    val none = stringResource(R.string.checker_kind_default)
    val other = stringResource(R.string.checker_kind_other)
    val label = stringResource(R.string.checker_kind)
    val sheet = stringResource(R.string.checker_mode_sheet)
    val options: List<Pair<String?, String>> = InkanChecker.RESERVED.map { it to it.ifEmpty { none } } + (PageSeals.KIND to "$sheet (${PageSeals.KIND})") + (null to other)
    ListRow(label, value = options.first { it.first == kind }.second) { picking = true }
    if (picking) ChoiceDialog(label, options, kind, { if (it == PageSeals.KIND) vm.setMode(CheckMode.SHEET) else vm.setKind(it) }, { picking = false })
    if (kind == null) {
        AppField(otherKind, { vm.setOtherKind(it) }, label, mono = true, kind = FieldKind.CHECKED)
        Muted(stringResource(R.string.checker_kind_help))
    }
    AppField(data, { vm.setData(it) }, stringResource(R.string.checker_data), mono = true, kind = FieldKind.CHECKED, focus = dataFocus)
    Muted(stringResource(R.string.checker_data_help))
    if (data.isNotEmpty()) {
        Muted(stringResource(R.string.checker_data_count, data.codePointCount(0, data.length)))
        if (!hex && CheckerText.hasInvisibleEdge(data)) Muted(stringResource(R.string.checker_data_edges))
    }
    TickRow(hex, { vm.setHex(it) }, stringResource(R.string.checker_data_hex), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun CheckResultCard(result: CheckResult, mode: CheckMode) {
    when (result) {
        CheckResult.Idle -> Muted(stringResource(if (mode == CheckMode.ANY) R.string.checker_idle_any else R.string.checker_idle_sheet))
        is CheckResult.Rejected -> ErrorText(problemText(result.rejection))
        is CheckResult.Drawn -> InfoCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                SealView(result.seal, 128.dp, generic = true)
                Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Fact(stringResource(R.string.checker_short), result.seal.code, mono = true, copyText = result.seal.fullCode, copyLabel = stringResource(R.string.copy_seal_label), copyKind = CopyKind.PRIVATE)
                    Fact(stringResource(R.string.checker_full), result.seal.fullCode, mono = true, copyText = result.seal.fullCode, copyLabel = stringResource(R.string.copy_seal_label), copyKind = CopyKind.PRIVATE)
                    Muted(stringResource(R.string.checker_cells, result.cells))
                }
            }
        }
    }
}

@Composable
private fun problemText(r: Rejection): String = when (r.problem) {
    CheckProblem.KIND_TOO_LONG -> stringResource(R.string.checker_err_kind_long)
    CheckProblem.NOT_UTF8 -> stringResource(R.string.checker_err_utf8)
    CheckProblem.UNASSIGNED -> stringResource(R.string.checker_err_unassigned, r.detail)
    CheckProblem.HEX_ODD -> stringResource(R.string.checker_err_hex_odd)
    CheckProblem.HEX_DIGIT -> stringResource(R.string.checker_err_hex_digit)
    CheckProblem.PRINT_ID -> stringResource(R.string.checker_err_print_id)
    CheckProblem.PAGE -> stringResource(R.string.checker_err_page)
    CheckProblem.WALLET -> stringResource(R.string.checker_err_wallet)
}
