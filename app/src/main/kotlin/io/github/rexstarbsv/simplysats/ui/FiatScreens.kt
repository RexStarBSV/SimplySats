// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rexstarbsv.simplysats.R
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import io.github.rexstarbsv.simplysats.core.model.CodeCheck
import io.github.rexstarbsv.simplysats.core.model.Fiat
import io.github.rexstarbsv.simplysats.core.model.FiatCurrency
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import io.github.rexstarbsv.simplysats.core.model.RateRefusal
import io.github.rexstarbsv.simplysats.core.vm.FiatError
import io.github.rexstarbsv.simplysats.core.vm.FiatViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors
import java.math.BigDecimal

/** The user's own fiat rate, for every screen that shows amounts. Null where there is none (a screen outside the app's root). */
val LocalFiat = staticCompositionLocalOf<FiatViewModel?> { null }

/** Makes the screen follow the rate: it is shown, changed or removed while the screen is open. */
@Composable
fun ObserveFiat() {
    LocalFiat.current?.observe()
}

@Composable
private fun fiatText(line: FiatLine, withRate: Boolean): String {
    val locale = currentLocale()
    if (withRate && line.rate.isNotEmpty()) {
        return stringResource(if (line.old) R.string.fiat_line_rate_old else R.string.fiat_line_rate, line.figure.text, line.rate, formatDate(line.enteredOn, locale))
    }
    return stringResource(if (line.old) R.string.fiat_line_old else R.string.fiat_line, line.figure.text, formatDate(line.enteredOn, locale))
}

/** The fiat figure as secondary text: smaller and muted, never replacing the satoshi or BSV figure, free to wrap, and read out as a figure at the user's own rate. */
@Composable
fun FiatFigureText(line: FiatLine?, modifier: Modifier = Modifier, align: TextAlign? = null, withRate: Boolean = false) {
    if (line == null) return
    val text = fiatText(line, withRate)
    val spoken = stringResource(R.string.fiat_cd, text)
    Text(
        text,
        modifier.semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
        color = LocalSatsColors.current.muted,
        textAlign = align,
    )
}

/** The fiat figure for [sats], when a rate is set and the app is unlocked. */
@Composable
fun FiatBeside(sats: Long, modifier: Modifier = Modifier, align: TextAlign? = null, withRate: Boolean = false) {
    val fiat = LocalFiat.current ?: return
    val st = fiat.observe()
    if (st.rate == null) return
    FiatFigureText(fiat.line(sats, currentLocale()), modifier, align, withRate)
}

@Composable
fun fiatMenuValue(fiat: FiatViewModel): String {
    val st = fiat.observe()
    val rate = st.rate
    return when {
        !st.known -> stringResource(R.string.fiat_hidden)
        rate == null -> stringResource(R.string.fiat_off)
        else -> stringResource(R.string.fiat_menu_value, Fiat.formatRate(rate.ratePerBsv, currentLocale(), rate.decimals), rate.code)
    }
}

/** Type, change or remove the rate. Everything is said here: it is only shown beside amounts, never fetched, and it is the user's own number. */
@Composable
fun FiatDialog(vm: FiatViewModel) {
    val st = vm.observe()
    if (!st.editing) return
    val locale = currentLocale()
    val draft = vm.draft(locale)
    val offMain = rememberOffMain()
    val codeError = if (st.codeText.isNotBlank() && draft.code == CodeCheck.Invalid) stringResource(R.string.fiat_err_code) else null
    val refusal = (draft.rate as? RateCheck.Refused)?.why?.takeIf { st.rateText.isNotBlank() }
    val rateError = refusal?.let {
        when (it) {
            RateRefusal.EMPTY -> null
            RateRefusal.NOT_A_NUMBER -> stringResource(R.string.fiat_err_rate_number, Fiat.formatNumber(BigDecimal("12.50"), 2, 2, locale))
            RateRefusal.ZERO -> stringResource(R.string.fiat_err_rate_zero)
            RateRefusal.TOO_MANY_DECIMALS -> stringResource(R.string.fiat_err_rate_decimals)
            RateRefusal.TOO_MANY_DIGITS -> stringResource(R.string.fiat_err_rate_digits)
            RateRefusal.AMBIGUOUS -> stringResource(R.string.fiat_err_rate_ambiguous)
        }
    }
    AlertDialog(
        onDismissRequest = { vm.close() },
        title = { Text(stringResource(R.string.setting_fiat)) },
        text = {
            val rateFocus = rememberFieldFocus(true)
            Column(Modifier.verticalScroll(rememberProbedScroll("FiatScreens1")), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Body(stringResource(R.string.fiat_explain))
                Body(stringResource(R.string.fiat_own_number))
                Muted(stringResource(R.string.fiat_kept_note))
                if (!st.known) Muted(stringResource(R.string.fiat_hidden_note))
                st.rate?.let { Muted(stringResource(R.string.fiat_entered, formatDate(it.enteredOn, locale))) }
                var picking by remember { mutableStateOf(false) }
                val chosen = if (st.customMode) stringResource(R.string.fiat_custom) else FiatCurrency.byCode(st.codeText.trim())?.let { "${it.code}  ${it.symbol}" } ?: stringResource(R.string.fiat_code_label)
                Muted(stringResource(R.string.fiat_code_label))
                QuietButton(chosen, { picking = true }, Modifier.fillMaxWidth())
                if (picking) {
                    val customName = stringResource(R.string.fiat_custom)
                    ChoiceDialog(
                        stringResource(R.string.fiat_code_label),
                        listOf(FiatCurrency.CUSTOM_KEY to customName) + FiatCurrency.ALL.map { it.code to "${it.code}  ${it.symbol}" },
                        if (st.customMode) FiatCurrency.CUSTOM_KEY else st.codeText.trim(),
                        { if (it == FiatCurrency.CUSTOM_KEY) vm.pickCustom() else vm.pick(it) },
                        { picking = false },
                    )
                }
                if (st.customMode) AppField(st.codeText, { vm.setCode(it) }, stringResource(R.string.fiat_unit_name_label), error = codeError)
                if (st.rate?.displayable == false) WarningCard(stringResource(R.string.fiat_rename_note))
                AppField(
                    st.rateText, { vm.setRate(it) }, stringResource(R.string.fiat_rate_label),
                    keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal, error = rateError, focus = rateFocus,
                )
                val read = draft.rate as? RateCheck.Ok
                val code = draft.code as? CodeCheck.Ok
                if (read != null) Fiat.didYouMean(st.rateText, FiatCurrency.byCode(st.codeText.trim())?.decimals ?: FiatCurrency.CUSTOM_DECIMALS)?.let { Muted(stringResource(R.string.fiat_did_you_mean, Fiat.formatNumber(it, 0, 0, locale))) }
                if (read != null && code != null) Muted(stringResource(R.string.fiat_read_as, Fiat.formatRate(read.rate, locale, FiatCurrency.byCode(code.code)?.decimals ?: FiatCurrency.CUSTOM_DECIMALS), code.code))
                AppField(st.secretText, { vm.setSecret(it) }, stringResource(R.string.pin_or_password), password = true)
                ErrorText(
                    when (st.error) {
                        FiatError.WRONG_SECRET -> stringResource(R.string.error_password_wrong)
                        FiatError.THROTTLED -> pluralText(R.plurals.error_throttled, st.waitSeconds)
                        FiatError.UNAVAILABLE -> stringResource(R.string.fiat_err_unavailable)
                        null -> null
                    },
                )
                if (!st.known) QuietButton(stringResource(R.string.fiat_show), { offMain { vm.show(locale) } }, enabled = st.secretText.isNotEmpty())
                val editingKey = if (!st.customMode && FiatCurrency.byCode(st.codeText.trim()) != null) st.codeText.trim() else FiatCurrency.CUSTOM_KEY
                if (st.book.rates.containsKey(editingKey)) QuietButton(stringResource(R.string.fiat_remove), { offMain { vm.remove() } }, enabled = st.secretText.isNotEmpty())
            }
        },
        confirmButton = { QuietButton(stringResource(R.string.save), { offMain { vm.save(locale) } }, enabled = draft.canSave && st.secretText.isNotEmpty()) },
        dismissButton = { QuietButton(stringResource(R.string.cancel), { vm.close() }) },
    )
}
