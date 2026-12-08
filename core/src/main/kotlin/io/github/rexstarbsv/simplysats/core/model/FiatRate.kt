// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/**
 * A rate the user typed: [ratePerBsv] units of the currency named [code] for one BSV, entered on [enteredOn]. It is only
 * shown beside amounts. [code] is display text and is never used to look anything up.
 */
data class FiatRate(val code: String, val ratePerBsv: BigDecimal, val enteredOn: LocalDate) {
    init {
        require(Fiat.checkCode(code) is CodeCheck.Ok) { "not a display code" }
        require(Fiat.rateRefusal(ratePerBsv) == null) { "not a usable rate" }
    }

    /** sats / 100,000,000 * rate, exact, rounded half-even to [Fiat.DISPLAY_DECIMALS] places. The sign of [sats] is ignored. */
    fun fiatOf(sats: Long): BigDecimal = exactOf(sats).setScale(Fiat.DISPLAY_DECIMALS, RoundingMode.HALF_EVEN)

    /** The same figure before rounding. Multiplying by a power of ten is exact in decimal, so nothing is lost. */
    fun exactOf(sats: Long): BigDecimal = BigDecimal(sats).abs().multiply(ratePerBsv).movePointLeft(8)

    /** The figure for [sats] as text for [locale]: "0.01" with [FiatFigure.tiny] when a non-zero amount rounds to nothing, never "0.00" for it. */
    fun figure(sats: Long, locale: Locale): FiatFigure {
        val rounded = fiatOf(sats)
        val tiny = sats != 0L && rounded.signum() == 0
        val shown = if (tiny) BigDecimal.ONE.movePointLeft(Fiat.DISPLAY_DECIMALS) else rounded
        return FiatFigure(Fiat.formatNumber(shown, Fiat.DISPLAY_DECIMALS, Fiat.DISPLAY_DECIMALS, locale), tiny)
    }

    /** The three stored strings (code, rate, date), all plain text. */
    fun toStored(): StoredFiatRate = StoredFiatRate(code, ratePerBsv.toPlainString(), enteredOn.toString())

    companion object {
        /** The stored strings back to a rate. Anything missing, damaged or out of range is "no rate": it never throws. */
        fun fromStored(stored: StoredFiatRate?): FiatRate? {
            if (stored == null) return null
            return try {
                val code = (Fiat.checkCode(stored.code) as? CodeCheck.Ok)?.code?.takeIf { it == stored.code } ?: return null
                val rate = (Fiat.parseStored(stored.rate) as? RateCheck.Ok)?.rate?.takeIf { it.toPlainString() == stored.rate } ?: return null
                val date = LocalDate.parse(stored.date)
                if (date.toString() != stored.date || date.year !in 2000..9999) return null
                FiatRate(code, rate, date)
            } catch (e: RuntimeException) {
                null
            }
        }
    }
}

/** What the phone keeps: three strings. [of] gives null when any part is missing. */
data class StoredFiatRate(val code: String, val rate: String, val date: String) {
    companion object {
        fun of(code: String?, rate: String?, date: String?): StoredFiatRate? =
            if (code == null || rate == null || date == null) null else StoredFiatRate(code, rate, date)
    }
}

/** A fiat figure as text. [tiny] says the number is a lower bound ("less than 0.01"), not the figure itself. */
data class FiatFigure(val number: String, val tiny: Boolean)

/** A figure with what labels it: the code and the date the user entered the rate. */
data class FiatLine(val figure: FiatFigure, val code: String, val enteredOn: LocalDate)

sealed class CodeCheck {
    data class Ok(val code: String) : CodeCheck()
    object Empty : CodeCheck()
    object Invalid : CodeCheck()
}

/** [AMBIGUOUS]: the typed mark could be a thousands separator, so the number could be read 1000 times larger or smaller. */
enum class RateRefusal { EMPTY, NOT_A_NUMBER, ZERO, TOO_MANY_DECIMALS, TOO_MANY_DIGITS, AMBIGUOUS }

sealed class RateCheck {
    data class Ok(val rate: BigDecimal) : RateCheck()
    data class Refused(val why: RateRefusal) : RateCheck()
}

/** What opening or changing the sealed rate came to. Anything but [Done] leaves the rate hidden; none of it is ever damage. */
sealed interface FiatAccess<out T> {
    data class Done<T>(val value: T) : FiatAccess<T>
    object WrongSecret : FiatAccess<Nothing>
    data class Throttled(val waitSeconds: Int) : FiatAccess<Nothing>
    object Unavailable : FiatAccess<Nothing>
}

/**
 * Where the rate is kept: sealed under the lock key, so it is read and written only with the typed PIN or password.
 * A record that is missing, damaged or made under another key reads as no rate.
 */
interface FiatRateStore {
    fun read(secret: String): FiatAccess<FiatRate?>
    fun write(secret: String, rate: FiatRate?): FiatAccess<Unit>
}

/** Memory only, for the gallery and the tests. An empty [secret] accepts any typed secret. */
class MemoryFiatRateStore(var value: FiatRate? = null, private val secret: String = "") : FiatRateStore {
    override fun read(secret: String): FiatAccess<FiatRate?> = if (ok(secret)) FiatAccess.Done(value) else FiatAccess.WrongSecret
    override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> {
        if (!ok(secret)) return FiatAccess.WrongSecret
        value = rate
        return FiatAccess.Done(Unit)
    }

    private fun ok(typed: String) = this.secret.isEmpty() || typed == this.secret
}

object Fiat {
    const val DISPLAY_DECIMALS = 2
    const val MAX_RATE_DECIMALS = 8
    const val MAX_INTEGER_DIGITS = 12
    const val MAX_CODE_LENGTH = 6

    /** The symbols a code may carry, once, at its start or its end. */
    const val SYMBOLS = "\$€£¥₹₩₽₺₪₫฿¢₴₦"

    /** A name or code: 1 to [MAX_CODE_LENGTH] letters or digits, with at most one allowed symbol at either end (a symbol alone is fine). */
    fun checkCode(text: String): CodeCheck {
        val t = text.trim()
        if (t.isEmpty()) return CodeCheck.Empty
        var body = t
        var symbols = 0
        if (body.first() in SYMBOLS) { symbols++; body = body.drop(1) }
        if (body.isNotEmpty() && body.last() in SYMBOLS) { symbols++; body = body.dropLast(1) }
        val ok = symbols <= 1 && body.length <= MAX_CODE_LENGTH && body.all { it.isLetterOrDigit() } && (body.isNotEmpty() || symbols == 1)
        return if (ok) CodeCheck.Ok(t) else CodeCheck.Invalid
    }

    /** Null when [rate] may be kept: above zero, at most [MAX_RATE_DECIMALS] decimals and [MAX_INTEGER_DIGITS] integer digits. */
    fun rateRefusal(rate: BigDecimal): RateRefusal? {
        if (rate.signum() <= 0) return RateRefusal.ZERO
        if (rate.scale() > MAX_RATE_DECIMALS) return RateRefusal.TOO_MANY_DECIMALS
        if (rate.precision() - rate.scale() > MAX_INTEGER_DIGITS) return RateRefusal.TOO_MANY_DIGITS
        return null
    }

    /**
     * What the user typed as a rate. Digits with at most one decimal mark: the decimal mark of [locale], or a dot where the
     * dot is not that language's thousands separator. A mark that is a thousands separator in [locale] (the dot in German,
     * Spanish and Portuguese) is refused, and so is any mark followed by exactly three digits after one to three leading
     * digits ("60.000"): that could be read 1000 times larger or smaller. Anything else is refused too (grouping marks,
     * signs, spaces inside, exponents, other scripts' digits). Spaces at either end are trimmed. The value is exactly what
     * was typed: nothing is rounded.
     */
    fun parseRate(text: String, locale: Locale): RateCheck = parse(text, locale, typed = true)

    /** A rate as this app writes it to the vault: a dot and digits only, read without the checks for a typed number. */
    fun parseStored(text: String): RateCheck = parse(text, Locale.ROOT, typed = false)

    /** The rate as it is typed in [locale]: digits and that language's decimal mark, no grouping, every decimal kept. */
    fun typedForm(rate: BigDecimal, locale: Locale): String =
        rate.toPlainString().replace('.', DecimalFormatSymbols.getInstance(locale).decimalSeparator)

    private fun parse(text: String, locale: Locale, typed: Boolean): RateCheck {
        val t = text.trim()
        if (t.isEmpty()) return RateCheck.Refused(RateRefusal.EMPTY)
        val symbols = DecimalFormatSymbols.getInstance(locale)
        val marks = setOf('.', symbols.decimalSeparator)
        var mark = -1
        for ((i, c) in t.withIndex()) {
            when {
                c in '0'..'9' -> Unit
                c in marks && mark < 0 -> {
                    if (typed && c == symbols.groupingSeparator) return RateCheck.Refused(RateRefusal.AMBIGUOUS)
                    mark = i
                }
                else -> return RateCheck.Refused(RateRefusal.NOT_A_NUMBER)
            }
        }
        val whole = if (mark < 0) t else t.substring(0, mark)
        val frac = if (mark < 0) "" else t.substring(mark + 1)
        if (whole.isEmpty() && frac.isEmpty()) return RateCheck.Refused(RateRefusal.NOT_A_NUMBER)
        if (typed && frac.length == 3 && whole.length in 1..3 && whole[0] != '0') return RateCheck.Refused(RateRefusal.AMBIGUOUS)
        if (frac.length > MAX_RATE_DECIMALS) return RateCheck.Refused(RateRefusal.TOO_MANY_DECIMALS)
        if (whole.trimStart('0').length > MAX_INTEGER_DIGITS) return RateCheck.Refused(RateRefusal.TOO_MANY_DIGITS)
        val canonical = whole.trimStart('0').ifEmpty { "0" } + (if (frac.isEmpty()) "" else ".$frac")
        val value = BigDecimal(canonical)
        if (value.signum() == 0) return RateCheck.Refused(RateRefusal.ZERO)
        return RateCheck.Ok(value)
    }

    /** A number for a screen: the grouping mark and decimal mark of [locale], exact, half-even. */
    fun formatNumber(value: BigDecimal, minDecimals: Int, maxDecimals: Int, locale: Locale): String {
        val f = NumberFormat.getNumberInstance(locale) as DecimalFormat
        f.isGroupingUsed = true
        f.roundingMode = RoundingMode.HALF_EVEN
        f.minimumFractionDigits = minDecimals
        f.maximumFractionDigits = maxDecimals
        return f.format(value)
    }

    /** The rate as the user typed it, written for [locale]: every typed decimal is kept. */
    fun formatRate(rate: BigDecimal, locale: Locale): String =
        formatNumber(rate, rate.scale().coerceIn(0, MAX_RATE_DECIMALS), MAX_RATE_DECIMALS, locale)
}
