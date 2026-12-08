// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.model.CodeCheck
import io.github.rexstarbsv.simplysats.core.model.Fiat
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import io.github.rexstarbsv.simplysats.core.model.StoredFiatRate
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Target 11: the typed fiat rate and code, and the three stored strings. Only a refusal or a valid value, never an exception or a hang. */
class FiatRateFuzzTest {
    private val day = LocalDate.of(2026, 12, 5)
    private val locales = listOf("en", "de", "es", "fr", "ja", "pt", "ru", "zh-CN").map { Locale.forLanguageTag(it) }

    private val corpus = listOf(
        "12.50", "12,50", "0.00000001", "999999999999.99999999", "1", "0", "0.0", "-1", "1e5", "1.2.3", "1,234.5", ".5", "5.",
        "1000000000000", "1.123456789", " 7 ", "٣.٤", "１２.５", "USD", "US\$", "€", "руб", "元", "TOOLONGCODE", "2026-12-05",
    ).map { it.toByteArray(Charsets.UTF_8) }

    private fun text(b: ByteArray) = String(b, Charsets.UTF_8)

    @Test
    fun `a typed rate is refused or valid, and an accepted rate round-trips through storage`() {
        val s = FuzzKit.campaign("fiat-rate", corpus, maxLen = 400) { input, stats ->
            val t = text(input)
            val locale = locales[(input.firstOrNull()?.toInt() ?: 0).and(0x7f) % locales.size]
            when (val r = Fiat.parseRate(t, locale)) {
                is RateCheck.Ok -> {
                    stats.accepted++
                    assertTrue(r.rate.signum() > 0, "above zero")
                    assertTrue(r.rate.scale() in 0..Fiat.MAX_RATE_DECIMALS, "decimals")
                    assertTrue(r.rate.precision() - r.rate.scale() <= Fiat.MAX_INTEGER_DIGITS, "integer digits")
                    assertNull(Fiat.rateRefusal(r.rate))
                    val rate = FiatRate("USD", r.rate, day)
                    assertEquals(rate, FiatRate.fromStored(rate.toStored()), "round trip")
                    assertEquals(rate, FiatRate.fromStored(FiatRate.fromStored(rate.toStored())!!.toStored()))
                    val f = rate.figure(1_234_567_890L, locale)
                    assertTrue(f.number.isNotEmpty())
                }
                is RateCheck.Refused -> stats.refused++
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a typed code is refused or valid, and stored strings are a rate or no rate`() {
        val s = FuzzKit.campaign("fiat-code-stored", corpus, maxLen = 400) { input, stats ->
            val t = text(input)
            when (val c = Fiat.checkCode(t)) {
                is CodeCheck.Ok -> {
                    stats.accepted++
                    assertTrue(c.code.length <= Fiat.MAX_CODE_LENGTH + 2, "length")
                    assertEquals(c.code, (Fiat.checkCode(c.code) as CodeCheck.Ok).code, "stable")
                }
                else -> stats.refused++
            }
            val half = t.length / 2
            val got = FiatRate.fromStored(StoredFiatRate(t.take(half), t.drop(half), t))
            if (got != null) {
                assertNotNull(got.toStored())
                assertEquals(got, FiatRate.fromStored(got.toStored()))
            }
            FiatRate.fromStored(StoredFiatRate("USD", t, "2026-12-05"))?.let { assertEquals(it, FiatRate.fromStored(it.toStored())) }
            FiatRate.fromStored(StoredFiatRate("USD", "12.5", t))
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
