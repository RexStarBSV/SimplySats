// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.text.DecimalFormatSymbols
import java.util.Locale

object Amounts {
    const val SATS_PER_BSV = 100_000_000L

    fun group(n: Long): String {
        val neg = n < 0
        val digits = Math.abs(n).toString()
        val sb = StringBuilder()
        for ((i, c) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
            sb.append(c)
        }
        return (if (neg) "-" else "") + sb
    }

    fun format(sats: Long, unit: AmountUnit): String = when (unit) {
        AmountUnit.SATS -> group(sats)
        AmountUnit.BSV -> {
            val whole = sats / SATS_PER_BSV
            val frac = Math.abs(sats % SATS_PER_BSV).toString().padStart(8, '0')
            val sign = if (sats < 0 && whole == 0L) "-" else ""
            sign + group(whole) + "." + frac
        }
    }

    /**
     * The same figure as [format], written for a person who reads [locale]: its grouping mark and its decimal sign. Only
     * for text shown on a screen. A file, a QR code, a URI, the network and the amount field use [format], which never
     * depends on a locale.
     */
    fun formatShown(sats: Long, unit: AmountUnit, locale: Locale): String = localize(format(sats, unit), locale)

    /** A whole number shown on a screen, grouped for [locale]. */
    fun groupShown(n: Long, locale: Locale): String = localize(group(n), locale)

    private fun localize(plain: String, locale: Locale): String {
        val symbols = DecimalFormatSymbols.getInstance(locale)
        return plain.map { if (it == ',') symbols.groupingSeparator else if (it == '.') symbols.decimalSeparator else it }.joinToString("")
    }

    /** The figure as the amount field holds it: [format] without grouping marks, so it never contains a comma. */
    fun formatPlain(sats: Long, unit: AmountUnit): String = format(sats, unit).replace(",", "")

    /** A typed amount with a comma anywhere is refused: a decimal comma must never be read as a grouping mark. */
    fun hasComma(text: String): Boolean = text.contains(',')

    /** Parses what the user typed in the given unit. Null when it is not a valid non-negative amount, and for any comma. */
    fun parse(text: String, unit: AmountUnit): Long? {
        if (hasComma(text)) return null
        val t = text.trim()
        if (t.isEmpty()) return null
        return when (unit) {
            AmountUnit.SATS -> if (t.all { it in '0'..'9' } && t.length <= 15) t.toLong() else null
            AmountUnit.BSV -> {
                val parts = t.split('.')
                if (parts.size > 2) return null
                val frac = parts.getOrElse(1) { "" }
                if (parts[0].isEmpty() && frac.isEmpty()) return null
                val whole = parts[0].ifEmpty { "0" }
                if (!whole.all { it in '0'..'9' } || !frac.all { it in '0'..'9' }) return null
                if (frac.length > 8 || whole.length > 8) return null
                whole.toLong() * SATS_PER_BSV + frac.padEnd(8, '0').toLong()
            }
        }
    }
}
