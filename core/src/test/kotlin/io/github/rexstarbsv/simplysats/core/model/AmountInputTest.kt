// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AmountInputTest {
    private fun typed(old: String, ch: Char, unit: AmountUnit = AmountUnit.BSV) = AmountInput.edit(old, old + ch, unit)

    @Test
    fun eightDecimalsAreTakenAndTheNinthIsNot() {
        assertNull(typed("0.1234567", '8').problem)
        assertEquals("0.12345678", typed("0.1234567", '8').text)
        val ninth = typed("0.12345678", '9')
        assertEquals(AmountProblem.TOO_MANY_DECIMALS, ninth.problem)
        assertEquals("0.12345678", ninth.text)
    }

    @Test
    fun aLongPasteIsRefusedWholeNotCutOrRounded() {
        val e = AmountInput.edit("", "1.123456789012", AmountUnit.BSV)
        assertEquals(AmountProblem.TOO_MANY_DECIMALS, e.problem)
        assertEquals("", e.text)
        assertEquals("2", AmountInput.edit("2", "0.000000001", AmountUnit.BSV).text)
    }

    @Test
    fun satsTakeWholeNumbersOnly() {
        assertEquals(AmountProblem.NOT_WHOLE, typed("12", '.', AmountUnit.SATS).problem)
        assertEquals("12", typed("12", '.', AmountUnit.SATS).text)
        assertEquals(AmountProblem.NOT_WHOLE, AmountInput.edit("", "1.5", AmountUnit.SATS).problem)
        assertNull(typed("12", '3', AmountUnit.SATS).problem)
    }

    @Test
    fun theCommaIsNotMadeIntoADotAndStaysARefusedAmount() {
        assertEquals(AmountProblem.COMMA_USE, AmountInput.edit("0", "0,", AmountUnit.BSV).problem)
        assertNull(Amounts.parse("0,5", AmountUnit.BSV))
        assertEquals(50_000_000L, Amounts.parse("0.5", AmountUnit.BSV))
    }

    @Test
    fun theWholeLimitAndTheSupplyShapeStayAsTheParserHasThem() {
        assertEquals(99_999_999L * Amounts.SATS_PER_BSV + 99_999_999L, Amounts.parse("99999999.99999999", AmountUnit.BSV))
        assertNull(Amounts.parse("100000000", AmountUnit.BSV))
        assertNull(Amounts.parse("1.123456789", AmountUnit.BSV))
    }

    @Test
    fun switchingUnitsIsExact() {
        for (sats in listOf(1L, 99_999_999L, 100_000_000L, 999_999_999_999_999L, 123_456_789L)) {
            val bsv = Amounts.formatPlain(sats, AmountUnit.BSV)
            assertEquals(sats, Amounts.parse(bsv, AmountUnit.BSV))
            assertEquals(sats, Amounts.parse(Amounts.formatPlain(sats, AmountUnit.SATS), AmountUnit.SATS))
        }
        assertEquals("0.00000001", Amounts.formatPlain(1, AmountUnit.BSV))
    }

    @Test
    fun whitespaceAndNewlinesAreTrimmedBeforeCountingAndTheCodeNeverShrinksToNothing() {
        assertEquals(AmountProblem.TOO_MANY_DECIMALS, AmountInput.edit("", "0.123456789\n", AmountUnit.BSV).problem)
        assertNull(AmountInput.edit("", " 0.12345678\n", AmountUnit.BSV).problem)
        assertEquals(QrFit.MIN_SIDE, QrFit.within(280f, 0f))
    }

    @Test
    fun aCommaIsAThousandsMarkOnlyWhenWellFormedAndNeverADecimalPoint() {
        assertEquals(1_000L, Amounts.parse("1,000", AmountUnit.SATS))
        assertEquals(1_000L * Amounts.SATS_PER_BSV, Amounts.parse("1,000", AmountUnit.BSV))
        assertEquals(1_000L * Amounts.SATS_PER_BSV + 50_000_000L, Amounts.parse("1,000.5", AmountUnit.BSV))
        assertEquals(12_345_678L * Amounts.SATS_PER_BSV, Amounts.parse("12,345,678", AmountUnit.BSV))
        assertEquals(12_345_678L, Amounts.parse("12,345,678", AmountUnit.SATS))
        for (bad in listOf("0,005", "1,5", "1,00,000", ",5", "1,", "1,0000", "01,000")) {
            assertNull(Amounts.parse(bad, AmountUnit.BSV), bad)
            assertNull(Amounts.parse(bad, AmountUnit.SATS), bad)
            assertEquals(true, Amounts.hasComma(bad), bad)
        }
        assertEquals(false, Amounts.hasComma("1,000.25"))
    }

    @Test
    fun typingAndPasteBehaveTheSameForGroupedAmounts() {
        assertEquals("1,000.12345678", AmountInput.edit("", "1,000.12345678", AmountUnit.BSV).text)
        val over = AmountInput.edit("1,000.12345678", "1,000.123456789", AmountUnit.BSV)
        assertEquals(AmountProblem.TOO_MANY_DECIMALS, over.problem)
        assertEquals("1,000.12345678", over.text)
        assertEquals(AmountProblem.NOT_WHOLE, AmountInput.edit("", "1,000.5", AmountUnit.SATS).problem)
    }

    @Test
    fun oneThousandFiveHundredCanBeTypedKeyByKeyAndOneCommaFiveIsOnlyAHint() {
        var text = ""
        for (ch in "1,500") {
            val e = AmountInput.edit(text, text + ch, AmountUnit.SATS)
            assertNull(e.problem, "typing $ch after '$text'")
            text = e.text
        }
        assertEquals("1,500", text)
        val stuck = AmountInput.edit("1,", "1,5", AmountUnit.BSV)
        assertNull(stuck.problem)
        assertEquals("1,5", stuck.text)
        assertNull(Amounts.parse("1,5", AmountUnit.BSV))
        assertEquals(true, Amounts.hasComma("1,5"))
    }

    @Test
    fun textThatCanNeverBeValidIsRefusedAtOnceAndPasteFollowsTheSameRule() {
        for ((old, new) in listOf("0" to "0,", "" to ",5", "1," to "1,0000", "1,000" to "1,000,0000", "1,000.5" to "1,000.5,", "1.5" to "1.5.", "1,00" to "1,00,")) {
            val e = AmountInput.edit(old, new, AmountUnit.BSV)
            assertEquals(AmountProblem.COMMA_USE, e.problem, "$old -> $new")
            assertEquals(old, e.text)
        }
        assertEquals(AmountProblem.COMMA_USE, AmountInput.edit("", "1,00,000", AmountUnit.BSV).problem)
        assertNull(AmountInput.edit("", "12,345,678.5", AmountUnit.BSV).problem)
        assertNull(AmountInput.edit("", "1,", AmountUnit.BSV).problem)
        assertNull(AmountInput.edit("", "1,500.", AmountUnit.BSV).problem)
        assertEquals(AmountProblem.COMMA_USE, AmountInput.edit("", "1,5.5", AmountUnit.BSV).problem)
    }

    @Test
    fun anyValidSupplyAmountFitsTheSatsText() {
        val max = "9999999999999999"
        assertEquals(9_999_999_999_999_999L, Amounts.parse(max, AmountUnit.SATS))
        assertEquals(Amounts.parse("99999999.99999999", AmountUnit.BSV), Amounts.parse(Amounts.formatPlain(Amounts.parse("99999999.99999999", AmountUnit.BSV)!!, AmountUnit.SATS), AmountUnit.SATS))
        assertEquals(2_100_000_000_000_000L, Amounts.parse("2100000000000000", AmountUnit.SATS))
    }
}
