// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Amounts
import io.github.rexstarbsv.simplysats.core.model.Fiat
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Target 12: every amount the app reads from typed text (sats, BSV, the amount of a bitcoin: URI, a stored or typed fiat rate).
 * Only a refusal (null, Invalid, Refused) or a value that an independent BigDecimal reading agrees with, never an exception,
 * a wrong sum or an overflow.
 */
class AmountFuzzTest {
    private val address = "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"
    private val locales = listOf("en", "de", "es", "fr", "ja", "pt", "ru", "zh-CN").map { Locale.forLanguageTag(it) }

    private val corpus = listOf(
        "0", "1", "21000000", "999999999999999", "1000000000000000", "0.00000001", "0.000000001", "1.5", "99999999.99999999",
        "100000000.0", "1,5", "1,000", "1.000,5", ".5", "5.", ".", "", " ", " 7 ", "-1", "+1", "1e8", "1E-8", "0x10", "٣.٤", "１２",
        "1.2.3", "00000001.00000000", "9223372036854775807", "bitcoin:$address?amount=1.5", "bitcoin:$address?amount=0.00000001",
        "bitcoin:$address?amount=1&amount=2", "bitcoin:$address", "BITCOIN:$address?amount=", "bitcoin:$address?label=x&amount=3",
        "bitcoin:$address?amount=1,5", address, "alice@example.com",
    ).map { it.toByteArray(Charsets.UTF_8) }

    private fun text(b: ByteArray) = String(b, Charsets.UTF_8)

    /** The value an independent reading gives, or null when the text is not a plain non-negative amount of the shape the field allows. */
    private fun oracle(raw: String, unit: AmountUnit): BigInteger? {
        var t = raw.trim()
        if (',' in t) {
            if (!Regex("[1-9][0-9]{0,2}(,[0-9]{3})+(\\.[0-9]*)?").matches(t)) return null
            t = t.replace(",", "")
        }
        if (t.isEmpty()) return null
        return when (unit) {
            AmountUnit.SATS -> if (t.length <= 16 && Regex("[0-9]+").matches(t)) BigInteger(t) else null
            AmountUnit.BSV -> {
                val m = Regex("([0-9]*)(?:\\.([0-9]*))?").matchEntire(t) ?: return null
                val whole = m.groupValues[1]
                val frac = m.groupValues[2]
                if (whole.length > 8 || frac.length > 8) return null
                if (whole.isEmpty() && frac.isEmpty()) return null
                BigDecimal((whole.ifEmpty { "0" }) + "." + frac.ifEmpty { "0" }).movePointRight(8).toBigIntegerExact()
            }
        }
    }

    @Test
    fun `a typed amount is refused or exactly its value, never a crash or an overflow`() {
        val s = FuzzKit.campaign("amount-parse", corpus, maxLen = 200) { input, stats ->
            val t = text(input)
            for (unit in AmountUnit.values()) {
                val got = Amounts.parse(t, unit)
                val want = oracle(t, unit)
                if (got == null) {
                    stats.refused++
                    assertNull(want, "refused an amount the reference reads as $want ($unit)")
                } else {
                    stats.accepted++
                    assertTrue(got >= 0, "negative result $got")
                    assertEquals(want, BigInteger.valueOf(got), "wrong value for $unit")
                    if (unit == AmountUnit.SATS) assertTrue(got < 10_000_000_000_000_000L, "sats bound")
                    assertTrue(!Amounts.hasComma(t), "a comma was accepted")
                    // what the field shows for the value reads back as the same value, in both units
                    for (u2 in AmountUnit.values()) {
                        val shown = Amounts.formatPlain(got, u2)
                        assertTrue(',' !in shown, "plain figure holds a comma: $shown")
                        val back = Amounts.parse(shown, u2)
                        assertTrue(back == null || back == got, "$got shown as $shown in $u2 reads back as $back")
                        if (u2 == AmountUnit.BSV) assertEquals(got, back, "a BSV figure of $got did not read back")
                    }
                }
                if (Amounts.hasComma(t)) assertNull(got, "a comma must always be refused")
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a formatted amount of any size is parsed back to itself or refused, never to another sum`() {
        val s = FuzzKit.campaign("amount-format", listOf(ByteArray(8)), maxLen = 8, mutate = { r, _, _ ->
            val v = when (r.nextInt(4)) {
                0 -> r.nextLong()
                1 -> r.nextLong() % 1_000_000_000_000_000L
                2 -> Mutator.BOUNDARY[r.nextInt(Mutator.BOUNDARY.size)] + r.nextInt(5) - 2
                else -> (r.nextInt(10_000)).toLong() * 100_000_000L + r.nextInt(3) - 1
            }
            ByteArray(8) { ((v ushr (8 * it)) and 0xff).toByte() }
        }) { input, stats ->
            var v = 0L
            for (i in 7 downTo 0) v = (v shl 8) or (input[i].toLong() and 0xff)
            if (v < 0) { stats.refused++; return@campaign }
            for (unit in AmountUnit.values()) {
                for (shown in listOf(Amounts.format(v, unit), Amounts.formatPlain(v, unit))) {
                    val back = Amounts.parse(shown, unit)
                    assertTrue(back == null || back == v, "$v shown as $shown reads back as $back")
                }
                val plain = Amounts.parse(Amounts.formatPlain(v, unit), unit)
                val fits = if (unit == AmountUnit.SATS) v < 1_000_000_000_000_000L else v / Amounts.SATS_PER_BSV < 100_000_000L
                if (fits) { stats.accepted++; assertEquals(v, plain, "$v in $unit") } else stats.refused++
                assertTrue(Amounts.formatShown(v, unit, locales[(v and 7).toInt()]).isNotEmpty())
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a payment input is an address, a uri with an exact amount, a paymail or invalid`() {
        val s = FuzzKit.campaign("amount-uri", corpus, maxLen = 300) { input, stats ->
            val t = text(input)
            when (val p = PaymentInput.parse(t)) {
                is PaymentInput.Uri -> {
                    stats.accepted++
                    assertTrue(PaymentInput.looksLikeAddress(p.address))
                    if (p.sats != null) {
                        assertTrue(p.sats!! >= 0)
                        val body = t.trim().substring(8)
                        val amounts = body.substringAfter('?', "").split('&').filter { it.substringBefore('=') == "amount" }
                        assertTrue(amounts.isNotEmpty(), "an amount from nowhere")
                        assertEquals(oracle(amounts.last().substringAfter('=', ""), AmountUnit.BSV), BigInteger.valueOf(p.sats!!))
                    }
                    if (p.sats != null && p.sats!! > 0) assertEquals(p, PaymentInput.parse(PaymentInput.buildUri(p.address, p.sats)), "uri round trip")
                }
                is PaymentInput.Address -> { stats.accepted++; assertTrue(PaymentInput.looksLikeAddress(p.address)) }
                is PaymentInput.PayMail -> stats.accepted++
                PaymentInput.Invalid -> stats.refused++
            }
            // a uri built for any amount reads back as that amount
            val r = Random(t.hashCode().toLong())
            val sats = 1 + (r.nextLong() ushr 1) % 9_999_999_999_999_999L
            val built = PaymentInput.parse(PaymentInput.buildUri(address, sats))
            assertEquals(PaymentInput.Uri(address, sats), built, "built uri for $sats")
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `AMT-1 a bare dot is not an amount`() {
        assertNull(Amounts.parse(".", AmountUnit.BSV))
    }

    @Test
    fun `AMT-2 a request uri for 1000 BSV or more reads back as the same amount`() {
        val uri = PaymentInput.buildUri(address, 100_000_000_000L)
        assertEquals(PaymentInput.Uri(address, 100_000_000_000L), PaymentInput.parse(uri), uri)
    }

    @Test
    fun `a fiat rate typed or stored is refused or exact, and its typed form reads back`() {
        val s = FuzzKit.campaign("amount-fiat-rate", corpus, maxLen = 200) { input, stats ->
            val t = text(input)
            for (locale in locales) {
                when (val r = Fiat.parseRate(t, locale)) {
                    is RateCheck.Ok -> {
                        stats.accepted++
                        assertNull(Fiat.rateRefusal(r.rate))
                        val again = Fiat.parseRate(Fiat.typedForm(r.rate, locale), locale)
                        // the typed form of a rate may be refused as ambiguous (60.000), never read as another value
                        if (again is RateCheck.Ok) assertEquals(0, r.rate.compareTo(again.rate), "typed form of ${r.rate} in $locale")
                    }
                    is RateCheck.Refused -> stats.refused++
                }
            }
            val stored = Fiat.parseStored(t)
            if (stored is RateCheck.Ok) {
                assertTrue(stored.rate.signum() > 0)
                assertEquals(0, stored.rate.compareTo((Fiat.parseStored(stored.rate.toPlainString()) as RateCheck.Ok).rate))
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
