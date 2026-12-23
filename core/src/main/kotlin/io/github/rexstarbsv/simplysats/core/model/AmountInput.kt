// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/** Why an amount that was typed or pasted is not taken. */
enum class AmountProblem {
    /** BSV has 8 decimal places (1 sat is 0.00000001). */
    TOO_MANY_DECIMALS,

    /** Sats are whole numbers. */
    NOT_WHOLE,

    /** Not an amount at all (Done is refused with this). */
    NOT_AN_AMOUNT,

    /** A comma or point that can never lead to a well-formed amount (0, ,5 1,0000 a comma after the point, a second point). */
    COMMA_USE,
}

/**
 * The rule for an amount field. A change that would put more than 8 digits after the point in a BSV amount, or any point in
 * a sats amount, is not taken: the field keeps what it had and says why. A paste is one change, so an over-long paste is
 * refused whole and never cut or rounded. A comma is left to [Amounts.hasComma]: a thousands mark when well formed, otherwise refused. No floating point.
 */
object AmountInput {
    class Edit(val text: String, val problem: AmountProblem?)

    /** The text the field holds after [old] became [new] in [unit]. */
    fun edit(old: String, new: String, unit: AmountUnit): Edit {
        val p = problemOf(new, unit)
        return if (p != null) Edit(old, p) else Edit(new, null)
    }

    /** What is wrong with the characters of [text] as an amount in [unit]; null when the shape is fine. */
    fun problemOf(raw: String, unit: AmountUnit): AmountProblem? {
        if (neverValid(raw.trim())) return AmountProblem.COMMA_USE
        return shapeProblem(raw, unit)
    }

    private val PREFIX = Regex("""^[1-9]\d{0,2}(,\d{3})*(,\d{0,3})?$""")
    private val COMPLETE = Regex("""^[1-9]\d{0,2}(,\d{3})+$""")

    /**
     * The keystroke rule: text that could still become well formed is taken (1, 1,5, 1,500, 1,500.2), and text that never
     * can be is refused at once (0, ,5 1,0000 a comma after the point, a second point). Whether the amount is complete is
     * [Amounts.hasComma] and [Amounts.parse]; until it is, the action stays off and the hint shows.
     */
    internal fun neverValid(t: String): Boolean {
        val parts = t.split('.')
        if (parts.size > 2) return true
        val whole = parts[0]
        if (!whole.contains(',') && parts.size == 1) return false
        if (parts.size == 2 && parts[1].contains(',')) return true
        if (!whole.contains(',')) return false
        if (!PREFIX.matches(whole)) return true
        return parts.size == 2 && !COMPLETE.matches(whole)
    }

    private fun shapeProblem(raw: String, unit: AmountUnit): AmountProblem? = raw.trim().replace(",", "").let { text -> when (unit) {
        AmountUnit.SATS -> if (text.contains('.')) AmountProblem.NOT_WHOLE else null
        AmountUnit.BSV -> {
            val at = text.indexOf('.')
            if (at >= 0 && text.length - at - 1 > MAX_DECIMALS) AmountProblem.TOO_MANY_DECIMALS else null
        }
    } }

    const val MAX_DECIMALS = 8
}
