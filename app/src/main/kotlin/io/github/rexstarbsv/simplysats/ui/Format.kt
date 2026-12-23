// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.HonestLine
import io.github.rexstarbsv.simplysats.core.model.RouteState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun unitName(unit: AmountUnit): String =
    stringResource(if (unit == AmountUnit.BSV) R.string.unit_bsv else R.string.unit_sats)

@Composable
fun amountWithUnit(sats: Long, unit: AmountUnit): String = Amounts.formatShown(sats, unit, currentLocale()) + " " + unitName(unit)

/** The locale of the language the screen is in. Numbers and dates shown to a person follow it; nothing written to a file, a QR code, a URI or the network does. */
@Composable
fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
fun levelName(level: ColdLevel): String = stringResource(
    when (level) {
        ColdLevel.ONE -> R.string.level_one
        ColdLevel.TWO -> R.string.level_two
        ColdLevel.THREE -> if (LocalLevel3.current) R.string.level_three else R.string.level_three_off
    },
)

fun honestLineRes(line: HonestLine): Int = when (line) {
    HonestLine.NOT_COLD -> R.string.honest_not_cold
    HonestLine.TYPE_WORDS -> R.string.level_two_honest
    HonestLine.SIGNER -> R.string.honest_signer
    HonestLine.WATCH_ONLY -> R.string.honest_watch_only
}

@Composable
fun honestLineText(line: HonestLine): String = stringResource(honestLineRes(line))

@Composable
fun levelShort(level: ColdLevel): String = stringResource(
    when (level) {
        ColdLevel.ONE -> R.string.level_one_short
        ColdLevel.TWO -> R.string.level_two_short
        ColdLevel.THREE -> R.string.level_three_short
    },
)

@Composable
fun levelBlurb(level: ColdLevel): String = stringResource(
    when (level) {
        ColdLevel.ONE -> R.string.level_one_blurb
        ColdLevel.TWO -> R.string.level_two_blurb
        ColdLevel.THREE -> R.string.level_three_blurb
    },
)

@Composable
fun routeName(route: RouteState): String = stringResource(
    when (route) {
        RouteState.TOR -> R.string.route_tor
        RouteState.TOR_STARTING -> R.string.route_tor_starting
        RouteState.NONE -> R.string.route_none
        RouteState.DIRECT -> R.string.route_direct
    },
)

fun formatDate(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

fun formatTime(millis: Long, locale: Locale): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))

fun formatDateTime(millis: Long, locale: Locale): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))

fun shortAddress(a: String): String = if (a.length > 14) a.take(6) + "..." + a.takeLast(6) else a
