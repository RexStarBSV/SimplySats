// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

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
     * The same figure as [format]. One number format in every language: "." is the decimal point and "," groups thousands, on a
     * screen, in a file, in a QR code and in the amount field alike. [locale] is kept for the callers and is not read.
     */
    @Suppress("UNUSED_PARAMETER")
    fun formatShown(sats: Long, unit: AmountUnit, locale: Locale): String = format(sats, unit)

    /** A whole number shown on a screen, grouped for [locale]. */
    @Suppress("UNUSED_PARAMETER")
    fun groupShown(n: Long, locale: Locale): String = group(n)

    /** The figure as the amount field holds it: [format] without grouping marks, so it never contains a comma. */
    fun formatPlain(sats: Long, unit: AmountUnit): String = format(sats, unit).replace(",", "")

    private val GROUPED = Regex("""^[1-9]\d{0,2}(,\d{3})+(\.\d*)?$""")

    /**
     * A comma is never a decimal point; only the point is. A comma is a thousands mark, and only when the grouping is well
     * formed (1,000 or 12,345,678.5). True when the text has a comma that is not: it is refused, never read as a point.
     */
    fun hasComma(text: String): Boolean = text.trim().let { it.contains(',') && !GROUPED.matches(it) }

    /** Parses what the user typed in the given unit. Null when it is not a valid non-negative amount, and for a comma that is not a well-formed thousands mark. */
    fun parse(text: String, unit: AmountUnit): Long? {
        if (hasComma(text)) return null
        val t = text.trim().replace(",", "")
        if (t.isEmpty()) return null
        return when (unit) {
            AmountUnit.SATS -> if (t.all { it in '0'..'9' } && t.length <= 16) t.toLong() else null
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
