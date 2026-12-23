// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * A rate the user typed: [ratePerBsv] units of the currency [code] for one BSV, entered on [enteredOn]. [code] is an ISO 4217
 * code from [FiatCurrency.ALL] or, for a currency of the user's own, its name. It is only shown beside amounts and is never
 * used to look anything up.
 */
data class FiatRate(val code: String, val ratePerBsv: BigDecimal, val enteredOn: LocalDate) {
    init {
        require(FiatCurrency.byCode(code) != null || Fiat.checkCode(code) is CodeCheck.Ok || FiatCurrency.checkUnitName(code) != null) { "not a display code" }
        require(Fiat.rateRefusal(ratePerBsv) == null) { "not a usable rate" }
    }

    /** The currency of this rate from the list, or null for a unit of the user's own. */
    val currency: FiatCurrency? get() = FiatCurrency.byCode(code)

    /** A unit named by the user. */
    val custom: Boolean get() = currency == null

    /** The decimals the figure is rounded to: the currency's own (JPY 0, KWD 3), or 2 for a unit of the user's own. */
    val decimals: Int get() = currency?.decimals ?: FiatCurrency.CUSTOM_DECIMALS

    /**
     * Whether the figure may be shown. A name carried over from an earlier version that breaks today's rule for unit names
     * (a symbol, a digit, a look-alike of BSV) keeps its rate but shows no value until the user names the unit again.
     */
    val displayable: Boolean get() = currency != null || FiatCurrency.checkUnitName(code) != null

    /** Older than 30 days, or dated in the future: "old rate". A date in the future is never "just now". */
    fun isOld(today: LocalDate): Boolean = enteredOn.isAfter(today) || ChronoUnit.DAYS.between(enteredOn, today) > OLD_AFTER_DAYS

    /** sats / 100,000,000 * rate, exact, rounded half-even to the currency's own decimals. The sign of [sats] is ignored. */
    fun fiatOf(sats: Long): BigDecimal = exactOf(sats).setScale(decimals, RoundingMode.HALF_EVEN)

    /** The same figure before rounding. Multiplying by a power of ten is exact in decimal, so nothing is lost. */
    fun exactOf(sats: Long): BigDecimal = BigDecimal(sats).abs().multiply(ratePerBsv).movePointLeft(8)

    /** The figure for [sats]: one number format in every language, and the smallest step of the currency when a non-zero amount rounds to nothing. [locale] is ignored. */
    @Suppress("UNUSED_PARAMETER")
    fun figure(sats: Long, locale: Locale): FiatFigure {
        val rounded = fiatOf(sats)
        val tiny = sats != 0L && rounded.signum() == 0
        val shown = if (tiny) BigDecimal.ONE.movePointLeft(decimals) else rounded
        val number = Fiat.formatNumber(shown, decimals, decimals, Locale.ROOT)
        val label = unitLabel
        val cur = currency
        val text = when {
            label.isEmpty() -> number
            cur != null && cur.label != cur.code -> label + number
            cur != null -> "$label $number"
            else -> "$number $label"
        }
        return FiatFigure(number, tiny, (if (tiny) "< " else "") + text)
    }

    /** What stands with a figure: a symbol (before it) or a code or name (after it); nothing for a unit without a name. */
    val unitLabel: String get() = currency?.label ?: if (displayable) code else ""

    /** The three stored strings (code, rate, date), all plain text. */
    fun toStored(): StoredFiatRate = StoredFiatRate(code, ratePerBsv.toPlainString(), enteredOn.toString())

    companion object {
        const val OLD_AFTER_DAYS = 30L

        /** The stored strings back to a rate. Anything missing, damaged or out of range is "no rate": it never throws. */
        fun fromStored(stored: StoredFiatRate?): FiatRate? {
            if (stored == null) return null
            return try {
                val code = stored.code.takeIf { it.isNotEmpty() && it == it.trim() && (FiatCurrency.byCode(it) != null || Fiat.checkCode(it) is CodeCheck.Ok || FiatCurrency.checkUnitName(it) != null) } ?: return null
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
data class FiatFigure(val number: String, val tiny: Boolean, val text: String = number)

/** A figure with what labels it: the code and the date the user entered the rate. */
/** [rate] is "1 BSV = 60,000.00 USD" for the lines that name it (the send review). */
data class FiatLine(val figure: FiatFigure, val code: String, val enteredOn: LocalDate, val old: Boolean = false, val rate: String = "")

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

/**
 * The rate of each currency the user has typed, and the one shown. A currency of the list is kept under its ISO code, a unit of the
 * user's own under [FiatCurrency.CUSTOM_KEY] (one at a time, with its name in its rate).
 */
data class FiatBook(val rates: Map<String, FiatRate> = emptyMap(), val selected: String? = null) {
    val current: FiatRate? get() = selected?.let { rates[it] }

    fun with(rate: FiatRate): FiatBook = keyOf(rate).let { FiatBook(rates + (it to rate), it) }

    /** Takes one currency's rate away. If it was the one shown, another kept one is shown, or none. */
    fun without(key: String): FiatBook {
        val left = rates - key
        return FiatBook(left, if (selected == key || selected !in left) left.keys.firstOrNull() else selected)
    }

    fun show(key: String): FiatBook = if (key in rates) FiatBook(rates, key) else this

    companion object {
        fun keyOf(rate: FiatRate): String = if (rate.custom) FiatCurrency.CUSTOM_KEY else rate.code
        fun of(rate: FiatRate?): FiatBook = if (rate == null) FiatBook() else FiatBook().with(rate)
    }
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

    /** Every currency's rate and the one shown. A store that keeps one rate answers with that one. */
    fun readBook(secret: String): FiatAccess<FiatBook> = when (val r = read(secret)) {
        is FiatAccess.Done -> FiatAccess.Done(FiatBook.of(r.value))
        FiatAccess.WrongSecret -> FiatAccess.WrongSecret
        is FiatAccess.Throttled -> r
        FiatAccess.Unavailable -> FiatAccess.Unavailable
    }

    fun writeBook(secret: String, book: FiatBook): FiatAccess<Unit> = write(secret, book.current)
}

/** Memory only, for the gallery and the tests. An empty [secret] accepts any typed secret. */
class MemoryFiatRateStore(value: FiatRate? = null, private val secret: String = "") : FiatRateStore {
    var book: FiatBook = FiatBook.of(value)

    /** The rate shown. */
    var value: FiatRate?
        get() = book.current
        set(v) { book = FiatBook.of(v) }

    override fun read(secret: String): FiatAccess<FiatRate?> = if (ok(secret)) FiatAccess.Done(value) else FiatAccess.WrongSecret
    override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> {
        if (!ok(secret)) return FiatAccess.WrongSecret
        value = rate
        return FiatAccess.Done(Unit)
    }

    override fun readBook(secret: String): FiatAccess<FiatBook> = if (ok(secret)) FiatAccess.Done(book) else FiatAccess.WrongSecret
    override fun writeBook(secret: String, book: FiatBook): FiatAccess<Unit> {
        if (!ok(secret)) return FiatAccess.WrongSecret
        this.book = book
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
     * What the user typed as a rate, by the one number rule of the app in every language: "." is the only decimal point and a
     * comma only groups thousands, in groups of three ("60,000.5"); "60,00", "1,5" and ",5" are refused, never read as a
     * decimal. Digits only (no sign, exponent or other script). Spaces at either end are trimmed. The value is exactly what was
     * typed: nothing is rounded. [locale] is ignored.
     */
    @Suppress("UNUSED_PARAMETER")
    fun parseRate(text: String, locale: Locale): RateCheck = parse(text, typed = true)

    /** A rate as this app writes it to the vault: a dot and digits only, read without the checks for a typed number. */
    fun parseStored(text: String): RateCheck = parse(text, typed = false)

    /** The rate as it is typed: digits and a point, no grouping, every decimal kept. [locale] is ignored. */
    @Suppress("UNUSED_PARAMETER")
    fun typedForm(rate: BigDecimal, locale: Locale): String = rate.toPlainString()

    private val GROUPED = Regex("^[1-9]\\d{0,2}(,\\d{3})+$")

    private fun parse(text: String, typed: Boolean): RateCheck {
        val t = text.trim()
        if (t.isEmpty()) return RateCheck.Refused(RateRefusal.EMPTY)
        if (t.any { it !in '0'..'9' && it != '.' && (it != ',' || !typed) }) return RateCheck.Refused(RateRefusal.NOT_A_NUMBER)
        if (t.count { it == '.' } > 1) return RateCheck.Refused(RateRefusal.NOT_A_NUMBER)
        val rawWhole = t.substringBefore('.')
        val frac = t.substringAfter('.', "")
        if (',' in frac) return RateCheck.Refused(RateRefusal.AMBIGUOUS)
        if (',' in rawWhole && !GROUPED.matches(rawWhole)) return RateCheck.Refused(RateRefusal.AMBIGUOUS)
        val whole = rawWhole.replace(",", "")
        if (whole.isEmpty() && frac.isEmpty()) return RateCheck.Refused(RateRefusal.NOT_A_NUMBER)
        if (frac.length > MAX_RATE_DECIMALS) return RateCheck.Refused(RateRefusal.TOO_MANY_DECIMALS)
        if (whole.trimStart('0').length > MAX_INTEGER_DIGITS) return RateCheck.Refused(RateRefusal.TOO_MANY_DIGITS)
        val canonical = whole.trimStart('0').ifEmpty { "0" } + (if (frac.isEmpty()) "" else ".$frac")
        val value = BigDecimal(canonical)
        if (value.signum() == 0) return RateCheck.Refused(RateRefusal.ZERO)
        return RateCheck.Ok(value)
    }

    /** A number for a screen: "." for the decimal point and "," for thousands in every language, exact, half-even. [locale] is ignored. */
    @Suppress("UNUSED_PARAMETER")
    fun formatNumber(value: BigDecimal, minDecimals: Int, maxDecimals: Int, locale: Locale): String {
        val f = NumberFormat.getNumberInstance(Locale.ROOT) as DecimalFormat
        f.isGroupingUsed = true
        f.roundingMode = RoundingMode.HALF_EVEN
        f.minimumFractionDigits = minDecimals
        f.maximumFractionDigits = maxDecimals
        return f.format(value)
    }

    /**
     * The rate as the app reads it, grouped ("60,000.00", "0.004"): trailing zeros are dropped and then padded to [minDecimals], so
     * "60.000" (read as sixty) shows as "60.00" and the mistake can be seen. It is never rounded to the currency's decimals.
     */
    fun formatRate(rate: BigDecimal, locale: Locale, minDecimals: Int = 0): String {
        val r = rate.stripTrailingZeros()
        return formatNumber(r, maxOf(r.scale().coerceAtLeast(0), minDecimals), MAX_RATE_DECIMALS, locale)
    }

    /** "60.000" read as sixty for a currency with two decimals or fewer: the number it was probably meant to be (60,000), or null. */
    fun didYouMean(text: String, decimals: Int): BigDecimal? {
        val t = text.trim()
        if (decimals > 2 || !Regex("[1-9]\\d{0,2}\\.\\d{3}").matches(t)) return null
        return BigDecimal(t.replace(".", ""))
    }
}
