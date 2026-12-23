// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.AmountUnit
import io.github.rexstarbsv.simplysats.core.model.Fiat
import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import io.github.rexstarbsv.simplysats.core.vm.FiatViewModel
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import java.math.BigDecimal
import java.math.BigInteger
import java.time.LocalDate
import java.util.Locale
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Seeded, repeatable random edits of every amount field at once (send, request, the typed fiat rate), with the expected text, unit
 * and amount kept in this test's own model and never read back from the code's own labels. After every step: a field the user did
 * not touch keeps its amount to the satoshi; the shown text read in the shown unit is the amount the wallet would use (or both
 * are empty); a unit change alone changes no amount; the unit changes only by the user's own act; an emptied field holds nothing;
 * a plain valid number is never refused. A failure prints the seed, the step number and the last steps.
 */
class AmountFieldRandomEditTest {
    private val en = Locale.ENGLISH
    private val day = LocalDate.of(2026, 12, 21)
    private val address = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"

    // ---- the reference rules, written again here from the app's number rule, not taken from the code under test ----

    private val grouped = Regex("[1-9]\\d{0,2}(,\\d{3})+")
    private val prefix = Regex("[1-9]\\d{0,2}(,\\d{3})*(,\\d{0,3})?")

    /** Whether typing or pasting [text] into a field of [unit] is taken (otherwise the field keeps what it had). */
    private fun accepts(text: String, unit: AmountUnit): Boolean {
        val t = text.trim()
        if (t.count { it == '.' } > 1) return false
        val parts = t.split('.')
        val whole = parts[0]
        val frac = parts.getOrElse(1) { "" }
        if (frac.contains(',')) return false
        if (whole.contains(',')) {
            if (!prefix.matches(whole)) return false
            if (parts.size == 2 && !grouped.matches(whole)) return false
        }
        if (unit == AmountUnit.SATS && t.contains('.')) return false
        if (unit == AmountUnit.BSV && frac.length > 8) return false
        return true
    }

    /** The satoshis [text] stands for in [unit], or null for no amount. */
    private fun sats(text: String, unit: AmountUnit): BigInteger? {
        var t = text.trim()
        if (t.isEmpty()) return null
        if (t.contains(',')) {
            if (!Regex("[1-9]\\d{0,2}(,\\d{3})+(\\.\\d*)?").matches(t)) return null
            t = t.replace(",", "")
        }
        return when (unit) {
            AmountUnit.SATS -> if (Regex("\\d{1,16}").matches(t)) BigInteger(t) else null
            AmountUnit.BSV -> {
                val m = Regex("(\\d{0,8})(?:\\.(\\d{0,8}))?").matchEntire(t) ?: return null
                if (m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty()) return null
                BigDecimal((m.groupValues[1].ifEmpty { "0" }) + "." + m.groupValues[2].ifEmpty { "0" }).movePointRight(8).toBigIntegerExact()
            }
        }
    }

    private fun write(sats: BigInteger, unit: AmountUnit): String =
        if (unit == AmountUnit.SATS) sats.toString() else BigDecimal(sats).movePointLeft(8).setScale(8).toPlainString()

    private fun rate(text: String): BigDecimal? {
        var t = text.trim()
        if (t.isEmpty()) return null
        if (t.contains(',')) {
            if (!Regex("[1-9]\\d{0,2}(,\\d{3})+(\\.\\d*)?").matches(t)) return null
            t = t.replace(",", "")
        }
        val m = Regex("(\\d{0,12})(?:\\.(\\d{0,8}))?").matchEntire(t.trimStart('0').let { if (it.startsWith(".") || it.isEmpty()) "0$it" else it }) ?: return null
        if (m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty()) return null
        val v = BigDecimal((m.groupValues[1].ifEmpty { "0" }) + "." + m.groupValues[2].ifEmpty { "0" })
        return if (v.signum() > 0) v else null
    }

    // ---- the world: all the fields at once ----

    private class World(val env: TestEnv) {
        var settings = SettingsViewModel(env.services, fiatStore = MemoryFiatRateStore(secret = PASSWORD)).also { it.fiat.unlockWith(PASSWORD) }
        var send = SendViewModel(env.services, settings)
        var home = HomeViewModel(env.services, settings)
        var fiat: FiatViewModel = settings.fiat.also { it.open(Locale.ENGLISH) }
        // the model
        var sendText = ""; var sendUnit = AmountUnit.BSV; var sendMax = false
        var reqText = ""; var reqUnit = AmountUnit.BSV
        var rateText = ""
    }

    private val digits = "0123456789"
    private val glyphs = "0123456789.,"
    private val oddPastes = listOf(
        "1e5", "-3", " 12 ", "٣", "1,5", "1,000.5", "0.000000001", "99999999.99999999", "100000000", "  ", "\n5", "0,5", ",5", "1.5.5",
        "1,000,000", "12,345,678.12345678", "1,00,000", "007", ".", ",", "9".repeat(20), "0.".padEnd(14, '0') + "1", "1 000", " 5", "1,234.", "1.",
    )

    private fun randomText(r: Random, unit: AmountUnit): String {
        val n = r.nextInt(14)
        return buildString { repeat(n) { append(glyphs[r.nextInt(if (unit == AmountUnit.SATS && r.nextInt(3) > 0) 10 else glyphs.length)]) } }
    }

    private fun plainNumber(r: Random, unit: AmountUnit): String =
        if (unit == AmountUnit.SATS) (1 + r.nextInt(900_000)).toString() else (r.nextInt(2000)).toString() + (if (r.nextBoolean()) "." + digits.let { d -> (0 until 1 + r.nextInt(8)).map { d[r.nextInt(10)] }.joinToString("") } else "")

    private fun other(u: AmountUnit) = if (u == AmountUnit.BSV) AmountUnit.SATS else AmountUnit.BSV

    private fun run(seed: Long, steps: Int) {
        val r = Random(seed)
        var w = World(TestEnv(seeded = 1))
        val log = ArrayDeque<String>()
        fun fail(step: Int, why: String): Nothing = throw AssertionError("seed=$seed step=$step: $why; last steps: ${log.takeLast(12)}")

        fun check(step: Int, touched: String) {
            // send
            val st = w.send.state
            if (st.unit != w.sendUnit) fail(step, "the send unit is ${st.unit}, expected ${w.sendUnit}")
            if (st.amountText != w.sendText) fail(step, "the send text is '${st.amountText}', expected '${w.sendText}'")
            if (st.max != w.sendMax) fail(step, "send max is ${st.max}, expected ${w.sendMax}")
            val wantSend = if (w.sendMax) w.send.maxSats?.let { BigInteger.valueOf(it) } else sats(w.sendText, w.sendUnit)
            val usesSend = if (st.max) w.send.maxSats?.let { BigInteger.valueOf(it) } else io.github.rexstarbsv.simplysats.core.model.Amounts.parse(st.amountText, st.unit)?.let { BigInteger.valueOf(it) }
            if (usesSend != wantSend) fail(step, "the send amount the wallet would use is $usesSend, expected $wantSend (text '${st.amountText}' in ${st.unit})")
            if (w.sendText.isEmpty() && (st.max || usesSend != null)) fail(step, "an emptied send field holds an amount")
            // request
            val hs = w.home.state
            if (w.settings.state.unit != w.reqUnit) fail(step, "the menu unit is ${w.settings.state.unit}, expected ${w.reqUnit}")
            if (hs.requestText != w.reqText) fail(step, "the request text is '${hs.requestText}', expected '${w.reqText}'")
            val wantReq = sats(w.reqText, w.reqUnit)?.takeIf { it.signum() > 0 }
            if ((hs.requestSats?.let { BigInteger.valueOf(it) }) != wantReq) fail(step, "the request amount is ${hs.requestSats}, expected $wantReq (text '${w.reqText}' in ${w.reqUnit})")
            // fiat rate
            val fs = w.fiat.state
            if (fs.rateText != w.rateText) fail(step, "the rate text is '${fs.rateText}', expected '${w.rateText}'")
            val wantRate = rate(w.rateText)
            val got = (Fiat.parseRate(fs.rateText, en) as? RateCheck.Ok)?.rate
            if (wantRate != got && (wantRate == null || got == null || wantRate.compareTo(got) != 0)) fail(step, "the rate read from '${fs.rateText}' is $got, expected $wantRate")
        }

        for (step in 1..steps) {
            val field = r.nextInt(3)
            val before = Triple(w.sendText to w.sendUnit, w.reqText to w.reqUnit, w.rateText)
            val what: String
            when (field) {
                0 -> when (r.nextInt(14)) {
                    0, 1, 2, 3 -> { val c = glyphs[r.nextInt(glyphs.length)]; what = "send type '$c'"; setSend(w, w.sendText + c) }
                    4 -> { what = "send backspace"; setSend(w, w.sendText.dropLast(1)) }
                    5 -> { val t = randomText(r, w.sendUnit); what = "send replace all with '$t'"; setSend(w, t) }
                    6 -> { val t = oddPastes[r.nextInt(oddPastes.size)]; what = "send paste '$t'"; setSend(w, t) }
                    7 -> { val t = plainNumber(r, w.sendUnit); what = "send plain '$t'"; setSend(w, t); if (w.sendText != t) fail(step, "a plain valid number '$t' was refused: '${w.send.state.amountText}'") }
                    8 -> { what = "send unit switch from the field"; val a = sats(w.sendText, w.sendUnit); val oldText = w.sendText
                        w.send.toggleUnit(); w.sendUnit = other(w.sendUnit)
                        w.sendText = if (a != null) write(a, w.sendUnit) else ""
                        if (oldText.isNotEmpty() && a == null) log.add("(unconvertible text cleared)")
                    }
                    9 -> { what = "send menu unit switch (the send field keeps its own unit)"; val u = other(w.reqUnit); w.settings.setUnit(u); w.home.unitChanged(u); menuRequest(w, u) }
                    10 -> { what = "send max"; w.send.sendMax(); val m = w.send.maxSats; if (m != null) { w.sendText = write(BigInteger.valueOf(m), w.sendUnit); w.sendMax = true } }
                    11 -> { val x = if (r.nextBoolean()) plainNumber(r, AmountUnit.BSV).let { if (it.length > 12) "1.5" else it } else "1,500"; what = "send link prefill amount=$x"
                        w.send.setInput("bitcoin:$address?amount=$x")
                        val a = if (x.contains(',')) null else sats(x, AmountUnit.BSV)
                        if (a != null) { w.sendText = write(a, w.sendUnit); w.sendMax = false }
                    }
                    12 -> { what = "send clear"; setSend(w, ""); if (w.send.state.amountText != "" || w.send.state.max) fail(step, "a cleared send field still holds '${w.send.state.amountText}' max=${w.send.state.max}") }
                    else -> { what = "rotation (nothing changes)" }
                }
                1 -> when (r.nextInt(10)) {
                    0, 1, 2 -> { val c = glyphs[r.nextInt(glyphs.length)]; what = "request type '$c'"; setReq(w, w.reqText + c) }
                    3 -> { what = "request backspace"; setReq(w, w.reqText.dropLast(1)) }
                    4 -> { val t = randomText(r, w.reqUnit); what = "request replace all with '$t'"; setReq(w, t) }
                    5 -> { val t = oddPastes[r.nextInt(oddPastes.size)]; what = "request paste '$t'"; setReq(w, t) }
                    6 -> { val t = plainNumber(r, w.reqUnit); what = "request plain '$t'"; setReq(w, t); if (w.reqText != t) fail(step, "a plain valid number '$t' was refused") }
                    7 -> { val u = other(w.reqUnit); what = "request menu unit switch to $u"; w.settings.setUnit(u); w.home.unitChanged(u); menuRequest(w, u) }
                    8 -> { what = "request clear"; w.home.clearRequest(); w.reqText = "" }
                    else -> { what = "request dialog closed and reopened"; w.home.closeRequest(); w.home.openRequest() }
                }
                else -> when (r.nextInt(9)) {
                    0, 1, 2 -> { val c = glyphs[r.nextInt(glyphs.length)]; what = "rate type '$c'"; w.rateText += c; w.fiat.setRate(w.rateText) }
                    3 -> { what = "rate backspace"; w.rateText = w.rateText.dropLast(1); w.fiat.setRate(w.rateText) }
                    4 -> { val t = randomText(r, AmountUnit.BSV); what = "rate replace all with '$t'"; w.rateText = t; w.fiat.setRate(t) }
                    5 -> { val t = oddPastes[r.nextInt(oddPastes.size)]; what = "rate paste '$t'"; w.rateText = t; w.fiat.setRate(t) }
                    6 -> { val t = (1 + r.nextInt(99999)).toString() + (if (r.nextBoolean()) "." + (1 + r.nextInt(99999999)).toString().take(8) else ""); what = "rate plain '$t'"; w.rateText = t; w.fiat.setRate(t)
                        if (rate(t) != null && (Fiat.parseRate(t, en) !is RateCheck.Ok)) fail(step, "a plain valid rate '$t' was refused") }
                    7 -> { what = "rate dialog closed and reopened (a typed, unsaved rate is dropped)"; w.fiat.close(); w.fiat.open(en); w.rateText = "" }
                    else -> { what = "process recreation"
                        w = World(w.env); w.sendText = ""; w.sendUnit = AmountUnit.BSV; w.sendMax = false; w.reqText = ""; w.reqUnit = AmountUnit.BSV; w.rateText = "" }
                }
            }
            log.add(what); if (log.size > 40) log.removeFirst()
            check(step, what)
            // the untouched fields kept their amounts to the satoshi (the model of each is compared in check; this compares with the step before)
            if (field != 0 && !what.contains("menu unit") && !what.contains("recreation")) {
                if (sats(w.sendText, w.sendUnit) != sats(before.first.first, before.first.second)) fail(step, "the send amount moved while another field was edited")
            }
            if (field != 1 && !what.contains("menu unit") && !what.contains("recreation")) {
                if (sats(w.reqText, w.reqUnit) != sats(before.second.first, before.second.second)) fail(step, "the request amount moved while another field was edited")
            }
        }
    }

    private fun setSend(w: World, text: String) {
        val old = w.sendText
        w.send.setAmount(text)
        if (accepts(text, w.sendUnit)) { w.sendText = text; w.sendMax = false } else w.sendText = old
    }

    private fun setReq(w: World, text: String) {
        val old = w.reqText
        w.home.setRequestText(text)
        w.reqText = if (accepts(text, w.reqUnit)) text else old
    }

    /** The menu changed the unit: the request text follows exactly, or is cleared when it has no amount. */
    private fun menuRequest(w: World, u: AmountUnit) {
        val a = sats(w.reqText, w.reqUnit)?.takeIf { it.signum() > 0 }
        w.reqText = if (a != null) write(a, u) else ""
        w.reqUnit = u
    }

    @Test
    fun `random edits of every amount field at once keep every amount right`() {
        val steps = (System.getenv("AMOUNT_FIELD_STEPS") ?: "1000").toInt()
        val seeds = (System.getenv("AMOUNT_FIELD_SEEDS") ?: "3").toInt()
        for (s in 1..seeds) run(20261221L * 31 + s, steps)
        assertTrue(true)
    }
}
