// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FiatRateTest {
    private val day = LocalDate.of(2026, 12, 5)
    private fun rate(r: String, code: String = "USD") = FiatRate(code, BigDecimal(r), day)
    private val en = Locale.forLanguageTag("en")
    private val de = Locale.forLanguageTag("de")
    private val fr = Locale.forLanguageTag("fr")
    private val es = Locale.forLanguageTag("es")
    private val ja = Locale.forLanguageTag("ja")
    private val pt = Locale.forLanguageTag("pt")
    private val ru = Locale.forLanguageTag("ru")
    private val zh = Locale.forLanguageTag("zh-CN")
    private val all = listOf(en, de, es, fr, ja, pt, ru, zh)

    private fun parsed(text: String, locale: Locale = en) = (Fiat.parseRate(text, locale) as? RateCheck.Ok)?.rate
    private fun refused(text: String, locale: Locale = en) = (Fiat.parseRate(text, locale) as? RateCheck.Refused)?.why

    @Test
    fun `exact arithmetic and half-even rounding`() {
        assertEquals(BigDecimal("12.50"), rate("12.5").fiatOf(100_000_000))
        assertEquals(BigDecimal("0.00"), rate("12.5").fiatOf(0))
        // 1 sat at 50,000 per BSV is 0.0005; a half-cent tie goes to the even cent
        assertEquals(BigDecimal("0.12"), rate("100").fiatOf(125_000))
        assertEquals(BigDecimal("0.12"), rate("1").fiatOf(12_500_000))
        assertEquals(BigDecimal("0.14"), rate("1").fiatOf(13_500_000))
        assertEquals(BigDecimal("0.02"), rate("1").fiatOf(1_500_000))
        assertEquals(BigDecimal("0.02"), rate("1").fiatOf(2_500_000))
        assertEquals(BigDecimal("0.03"), rate("1").fiatOf(2_500_001))
        assertEquals(BigDecimal("0.01"), rate("1").fiatOf(500_001))
        assertEquals(BigDecimal("0.00"), rate("1").fiatOf(500_000))
    }

    @Test
    fun `a non-zero amount that rounds to nothing is less than 0 01, never 0 00`() {
        val f = rate("0.005").figure(1_000, en)
        assertTrue(f.tiny)
        assertEquals("0.01", f.number)
        val g = rate("50000").figure(1, en)
        assertTrue(g.tiny)
        assertEquals("0,01", rate("50000").figure(1, de).number)
        assertFalse(rate("50000").figure(0, en).tiny)
        assertEquals("0.00", rate("50000").figure(0, en).number)
        assertFalse(rate("50000").figure(1_000, en).tiny)
        assertEquals("0.50", rate("50000").figure(1_000, en).number)
    }

    @Test
    fun `a small rate shows the true figure for a large amount`() {
        val r = rate("0.005")
        assertEquals("5.00", r.figure(100_000_000_000L, en).number)
        assertFalse(r.figure(100_000_000_000L, en).tiny)
    }

    @Test
    fun `the sign of the amount is ignored`() {
        assertEquals(rate("20").figure(5_000_000, en), rate("20").figure(-5_000_000, en))
    }

    @Test
    fun `the 21 million BSV maximum at the maximum rate is exact`() {
        val max = rate("999999999999.99999999")
        val sats = 21_000_000L * 100_000_000L
        assertEquals(0, BigDecimal("20999999999999999999.79").compareTo(max.exactOf(sats)))
        assertEquals("20,999,999,999,999,999,999.79", max.figure(sats, en).number)
        assertEquals("20.999.999.999.999.999.999,79", max.figure(sats, de).number)
        assertNotNull(max.figure(Long.MAX_VALUE, en).number)
        assertNotNull(max.figure(Long.MIN_VALUE, en).number)
    }

    @Test
    fun `grouping and decimal marks follow the language`() {
        val r = rate("1234.5")
        val sats = 100_000_000L
        assertEquals("1,234.50", r.figure(sats, en).number)
        assertEquals("1.234,50", r.figure(sats, de).number)
        assertEquals("1,234.50", r.figure(sats, ja).number)
        assertEquals("1,234.50", r.figure(sats, zh).number)
        val big = rate("1234567.89")
        for (l in all) {
            val s = DecimalFormatSymbols.getInstance(l)
            val shown = big.figure(sats, l).number
            assertEquals("1${s.groupingSeparator}234${s.groupingSeparator}567${s.decimalSeparator}89", shown, l.toString())
        }
        assertEquals("1.234.567,89", big.figure(sats, es).number)
        assertEquals("1.234.567,89", big.figure(sats, pt).number)
        for (l in listOf(fr, ru)) {
            val s = DecimalFormatSymbols.getInstance(l)
            assertEquals(',', s.decimalSeparator, l.toString())
            assertTrue(s.groupingSeparator in setOf('\u202f', '\u00a0', ' '), "${l} grouping is a space: ${s.groupingSeparator.code}")
        }
    }

    @Test
    fun `parse accepts digits with one dot or the locale mark`() {
        assertEquals(BigDecimal("12.50"), parsed("12.50"))
        assertEquals(BigDecimal("12.50"), parsed(" 12.50 "))
        assertEquals(BigDecimal("12"), parsed("12"))
        assertEquals(BigDecimal("0.5"), parsed(".5"))
        assertEquals(BigDecimal("5"), parsed("5."))
        assertEquals(BigDecimal("5"), parsed("0005"))
        assertEquals(BigDecimal("12.5"), parsed("12,5", de))
        assertEquals(BigDecimal("12.5"), parsed("12.5", fr))
        assertEquals(BigDecimal("12.5"), parsed("12.5", ru))
        assertEquals(BigDecimal("12.5"), parsed("12,5", fr))
        assertEquals(BigDecimal("12.5"), parsed("12,5", ru))
        assertEquals(BigDecimal("12.5"), parsed("12,5", es))
        assertEquals(BigDecimal("12.5"), parsed("12.5", ja))
        assertEquals(BigDecimal("12.50000001"), parsed("12.50000001"))
        assertEquals(BigDecimal("999999999999"), parsed("999999999999"))
        assertEquals("12.50", parsed("12.50")!!.toPlainString())
    }

    @Test
    fun `parse refuses everything else`() {
        assertEquals(RateRefusal.EMPTY, refused(""))
        assertEquals(RateRefusal.EMPTY, refused("   "))
        assertEquals(RateRefusal.ZERO, refused("0"))
        assertEquals(RateRefusal.ZERO, refused("0.00"))
        assertEquals(RateRefusal.ZERO, refused("000.0"))
        for (bad in listOf("-5", "+5", "1e3", "1E3", "1e-3", "0x10", "abc", "1 000", "1,234", "1,5", "1.2.3", "1..2", ".", " . ", "1_000", "NaN", "Infinity", "\u0663", "\uff11\uff12", "1\u00a02", "1/2", "\$5", "5%")) {
            assertEquals(RateRefusal.NOT_A_NUMBER, refused(bad), bad)
        }
        assertEquals(RateRefusal.AMBIGUOUS, refused("1.234,5", de))
        assertEquals(RateRefusal.NOT_A_NUMBER, refused("1,2,3", de))
        assertEquals(RateRefusal.AMBIGUOUS, refused("1.2,3", de))
        assertEquals(RateRefusal.TOO_MANY_DECIMALS, refused("1.123456789"))
        assertEquals(RateRefusal.TOO_MANY_DECIMALS, refused("1,123456789", de))
        assertEquals(RateRefusal.TOO_MANY_DIGITS, refused("1000000000000"))
        assertEquals(RateRefusal.TOO_MANY_DIGITS, refused("1234567890123.5"))
        assertEquals(BigDecimal("1.12345678"), parsed("1.12345678"))
    }

    @Test
    fun `an accepted rate is the typed value exactly`() {
        for (t in listOf("0.00000001", "12.34567891".dropLast(1), "999999999999.99999999", "1", "0.1", "100.10")) {
            assertEquals(BigDecimal(t), parsed(t), t)
        }
    }

    @Test
    fun `codes`() {
        for (ok in listOf("USD", "eur", "BSV2", "元", "円", "руб", "\$", "€", "US\$", "\$US", "CAD\$", "£")) {
            assertEquals(ok, (Fiat.checkCode(ok) as? CodeCheck.Ok)?.code, ok)
        }
        assertEquals("USD", (Fiat.checkCode("  USD ") as CodeCheck.Ok).code)
        assertEquals(CodeCheck.Empty, Fiat.checkCode(""))
        assertEquals(CodeCheck.Empty, Fiat.checkCode("  "))
        for (bad in listOf("TOOLONG1", "U SD", "US-D", "\$\$", "\$US\$", "€€", "!", "US\u200bD", "a\nb", "\u202eUSD", "💲", "x.y", "<b>", "USD,", "A/B")) {
            assertEquals(CodeCheck.Invalid, Fiat.checkCode(bad), bad)
        }
        assertTrue(Fiat.checkCode("ABCDEF") is CodeCheck.Ok)
        assertTrue(Fiat.checkCode("ABCDEF\$") is CodeCheck.Ok)
        assertEquals(CodeCheck.Invalid, Fiat.checkCode("ABCDEFG"))
    }

    @Test
    fun `stored values round-trip`() {
        val r = FiatRate("EUR", BigDecimal("48.123"), LocalDate.of(2026, 1, 31))
        val s = r.toStored()
        assertEquals(StoredFiatRate("EUR", "48.123", "2026-01-31"), s)
        assertEquals(r, FiatRate.fromStored(s))
    }

    @Test
    fun `damaged or tampered stored values mean no rate and never throw`() {
        val good = StoredFiatRate("USD", "12.5", "2026-12-05")
        assertNotNull(FiatRate.fromStored(good))
        assertNull(FiatRate.fromStored(null))
        assertNull(StoredFiatRate.of(null, "1", "2026-12-05"))
        assertNull(StoredFiatRate.of("USD", null, "2026-12-05"))
        assertNull(StoredFiatRate.of("USD", "1", null))
        val bad = listOf(
            good.copy(code = ""), good.copy(code = "TOOLONG1"), good.copy(code = "U SD"), good.copy(code = "x".repeat(100_000)),
            good.copy(rate = ""), good.copy(rate = "0"), good.copy(rate = "-1"), good.copy(rate = "1e5"), good.copy(rate = "12,5"),
            good.copy(rate = "1".repeat(50)), good.copy(rate = "1.123456789"), good.copy(rate = "abc"), good.copy(rate = "NaN"),
            good.copy(rate = " 12.5"), good.copy(rate = "9".repeat(100_000)),
            good.copy(date = ""), good.copy(date = "2026-13-01"), good.copy(date = "2026-02-30"), good.copy(date = "yesterday"),
            good.copy(date = "2026-12-5"), good.copy(date = " 2026-12-05"), good.copy(date = "+12026-12-05"),
        )
        for (b in bad) assertNull(FiatRate.fromStored(b), b.toString().take(80))
    }

    @Test
    fun `the code is display text only`() {
        val a = FiatRate("USD", BigDecimal("2"), day)
        val b = FiatRate("EUR", BigDecimal("2"), day)
        assertEquals(a.figure(50_000_000, en).number, b.figure(50_000_000, en).number)
    }

    @Test
    fun `no floating point in the formatter`() {
        val src = java.io.File("src/main/kotlin/io/github/rexstarbsv/simplysats/core/model/FiatRate.kt").readText()
        for (word in listOf("Double", "Float", "toDouble", "toFloat", "Math.", "kotlin.math")) assertFalse(src.contains(word), word)
    }

    @Test
    fun `formatRate keeps every typed decimal`() {
        assertEquals("12.50", Fiat.formatRate(BigDecimal("12.50"), en))
        assertEquals("12,50", Fiat.formatRate(BigDecimal("12.50"), de))
        assertEquals("0.00000001", Fiat.formatRate(BigDecimal("0.00000001"), en))
        assertEquals("1,234.5", Fiat.formatRate(BigDecimal("1234.5"), en))
    }

    @Test
    fun `a mark that could be read as thousands is refused in every language, never read as a number`() {
        for (l in all) {
            assertEquals(RateRefusal.AMBIGUOUS, refused("60.000", l), "60.000 in $l")
            assertEquals(RateRefusal.AMBIGUOUS, refused("1.234", l), "1.234 in $l")
            assertEquals(RateRefusal.AMBIGUOUS, refused("999.999", l), "999.999 in $l")
            val dec = DecimalFormatSymbols.getInstance(l).decimalSeparator
            assertEquals(RateRefusal.AMBIGUOUS, refused("60${dec}000", l), "60${dec}000 in $l")
            // not ambiguous: four or more digits before, a leading zero, another count of decimals
            assertEquals(BigDecimal("1234.567"), parsed("1234${dec}567", l), "$l")
            assertEquals(BigDecimal("0.125"), parsed("0${dec}125", l), "$l")
            assertEquals(BigDecimal("60.0000"), parsed("60${dec}0000", l), "$l")
            assertEquals(BigDecimal("60.00"), parsed("60${dec}00", l), "$l")
            assertEquals(BigDecimal("60.5"), parsed("60${dec}5", l), "$l")
            assertEquals(BigDecimal("60"), parsed("60", l), "$l")
        }
        // where the dot groups thousands, any dot is refused, so it is never read as a decimal mark by mistake
        for (l in listOf(de, es, pt)) {
            assertEquals(RateRefusal.AMBIGUOUS, refused("60.5", l), "$l")
            assertEquals(RateRefusal.AMBIGUOUS, refused("1.234.567", l), "$l")
        }
        for (l in listOf(en, ja, zh, fr, ru)) assertEquals(BigDecimal("60.5"), parsed("60.5", l), "$l")
        for (l in listOf(en, ja, zh)) assertEquals(RateRefusal.NOT_A_NUMBER, refused("1,234", l), "$l")
    }

    @Test
    fun `the typed form of a rate is accepted by the language that wrote it`() {
        for (l in all) for (r in listOf("12.5", "50", "0.00000001", "1234.567", "48.12345678", "0.125")) {
            val typed = Fiat.typedForm(BigDecimal(r), l)
            assertEquals(BigDecimal(r), parsed(typed, l), "$r in $l as $typed")
        }
        assertEquals("12,5", Fiat.typedForm(BigDecimal("12.5"), de))
        assertEquals("12.5", Fiat.typedForm(BigDecimal("12.5"), en))
    }
}
