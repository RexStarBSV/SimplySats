// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.model.CodeCheck
import io.github.rexstarbsv.simplysats.core.model.FiatBook
import io.github.rexstarbsv.simplysats.core.model.FiatCurrency
import io.github.rexstarbsv.simplysats.core.model.Fiat
import io.github.rexstarbsv.simplysats.core.model.FiatAccess
import io.github.rexstarbsv.simplysats.core.model.FiatLine
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore
import io.github.rexstarbsv.simplysats.core.model.RateCheck
import java.time.LocalDate
import java.util.Locale

enum class FiatError { WRONG_SECRET, THROTTLED, UNAVAILABLE }

/**
 * [rate] is null when the user keeps none, and also while the app is locked: [known] says whether the sealed record has
 * been opened in this unlock. The texts are what is typed in the dialog; [secretText] is the PIN or password it asks for.
 */
data class FiatState(
    val rate: FiatRate? = null,
    /** Every currency's rate, and the one shown ([rate] is that one). */
    val book: FiatBook = FiatBook(),
    /** The dialog is on the unit of the user's own, whose name is [codeText]. */
    val customMode: Boolean = false,
    /** The rate was typed in this dialog (not only shown): a deliberate Save of it is dated today, the same number included. */
    val rateTyped: Boolean = false,
    val known: Boolean = false,
    val editing: Boolean = false,
    val codeText: String = "",
    val rateText: String = "",
    val secretText: String = "",
    val error: FiatError? = null,
    val waitSeconds: Int = 0,
) {
    override fun toString(): String = "FiatState(known=$known, editing=$editing, error=$error)"
}

/** What the dialog's two fields say now. [canSave] only when both are good. */
data class FiatDraft(val code: CodeCheck, val rate: RateCheck) {
    val canSave: Boolean get() = code is CodeCheck.Ok && rate is RateCheck.Ok
}

/**
 * The user's own fiat rate: typed, kept on the phone sealed under the lock key, shown beside amounts while the app is
 * unlocked. Nothing is fetched. With no rate, or while locked, every function here answers null, so the screens look as
 * they did before. The rate is never read by a spend, a signature, a
 * fee or a coin choice.
 */
class FiatViewModel(private val store: FiatRateStore, private val today: () -> LocalDate) : Store<FiatState>(FiatState()) {
    /** Every change of state goes through here, one at a time: a thread that opens the record never races the screen or a lock. */
    private val gate = Any()
    private var locks = 0

    private fun change(f: (FiatState) -> FiatState) = synchronized(gate) { update(f) }

    private fun epoch(): Int = synchronized(gate) { locks }

    /** Publishes [f] only if the app has not locked since [epoch] was read: a result that arrives after a lock is dropped. */
    private fun publish(epoch: Int, f: (FiatState) -> FiatState): Boolean = synchronized(gate) {
        if (epoch != locks) return false
        update(f)
        true
    }

    /** The app was unlocked with the typed [secret]: the sealed record is opened. A wrong or unreadable record leaves the rate hidden. */
    fun unlockWith(secret: String): Boolean {
        val e = epoch()
        val r = openRecord(secret)
        return r is FiatAccess.Done && publish(e) { it.copy(rate = r.value.current, book = r.value, known = true) }
    }

    /** The app locked: the rate is forgotten at once and every fiat figure is hidden. Any open or save under way is dropped when it ends. */
    fun lock() = synchronized(gate) {
        locks++
        update { FiatState() }
    }

    fun open(locale: Locale) = change {
        it.copy(editing = true, rateTyped = false, codeText = it.rate?.code.orEmpty(), customMode = it.rate?.custom == true, rateText = it.rate?.let { r -> Fiat.typedForm(r.ratePerBsv, locale) }.orEmpty(), secretText = "", error = null)
    }

    fun close() = change { it.copy(editing = false, secretText = "", error = null) }
    /**
     * The currency or unit name typed. A currency of the list is read as that currency; anything else is the name of a unit of
     * the user's own, and renaming a unit that has a rate clears that rate and its date: the new name needs a number of its own.
     */
    fun setCode(text: String) = change {
        // a changed name or code always clears the rate typed for the old one; whether it is a currency or a unit is decided only on Save
        val changed = text.trim() != it.codeText.trim()
        it.copy(codeText = text, rateText = if (changed) "" else it.rateText, rateTyped = if (changed) false else it.rateTyped)
    }

    /** The picker chose a currency of the list: its own rate (if one was typed) is shown for editing. */
    fun pick(code: String) = change {
        it.copy(codeText = code, customMode = false, rateTyped = false, rateText = it.book.rates[code]?.let { r -> Fiat.typedForm(r.ratePerBsv, Locale.ROOT) }.orEmpty(), secretText = "", error = null)
    }

    /** The picker chose "Custom": the unit's name and rate, if there are any. */
    fun pickCustom() = change {
        val r = it.book.rates[FiatCurrency.CUSTOM_KEY]
        it.copy(codeText = r?.code.orEmpty(), customMode = true, rateTyped = false, rateText = r?.let { v -> Fiat.typedForm(v.ratePerBsv, Locale.ROOT) }.orEmpty(), secretText = "", error = null)
    }
    fun setRate(text: String) = change { it.copy(rateText = text, rateTyped = true, error = null) }
    fun setSecret(text: String) = change { it.copy(secretText = text, error = null) }

    /** Opens the record with the typed secret (after a fingerprint unlock, which gives the app no key), then shows what it holds. */
    fun show(locale: Locale) {
        val e = epoch()
        val r = openRecord(state.secretText)
        if (r is FiatAccess.Done) {
            publish(e) {
                it.copy(
                    rate = r.value.current, book = r.value, known = true, rateTyped = false, codeText = r.value.current?.code.orEmpty(), customMode = r.value.current?.custom == true,
                    rateText = r.value.current?.let { v -> Fiat.typedForm(v.ratePerBsv, locale) }.orEmpty(), secretText = "", error = null,
                )
            }
        } else fail(e, r)
    }

    /** What the fields say, read for [locale] (its decimal mark is accepted, and a dot where the dot does not group thousands). */
    fun draft(locale: Locale): FiatDraft = FiatDraft(codeCheck(), Fiat.parseRate(state.rateText, locale))

    /** A currency of the list, or a unit name that passes the rule for names (one script, no digits, never a name for BSV). */
    private fun codeCheck(): CodeCheck {
        val t = state.codeText.trim()
        if (t.isEmpty()) return CodeCheck.Empty
        if (!state.customMode && FiatCurrency.byCode(t) != null) return CodeCheck.Ok(t)
        return FiatCurrency.checkUnitName(t)?.let { CodeCheck.Ok(it) } ?: CodeCheck.Invalid
    }

    /** Keeps the typed rate, dated today, sealed with the typed secret. False (and nothing kept) when a field or the secret is not good. */
    fun save(locale: Locale): Boolean {
        val d = draft(locale)
        val code = (d.code as? CodeCheck.Ok)?.code ?: return false
        val rate = (d.rate as? RateCheck.Ok)?.rate ?: return false
        // never write a book that was not read: after a fingerprint unlock the stored one is read first, and a failure refuses the save
        val base = baseBook() ?: return false
        val key = if (FiatCurrency.byCode(code) != null && !state.customMode) code else FiatCurrency.CUSTOM_KEY
        val existing = base.rates[key]
        // the date changes only when the user types a rate: an unchanged one keeps the date it was typed on
        val kept = if (!state.rateTyped && existing != null && existing.code == code && existing.ratePerBsv.compareTo(rate) == 0) existing else FiatRate(code, rate, today())
        return write(base.with(kept))
    }

    /** The stored book, read now when this unlock did not open it (a fingerprint unlock). Null, with the reason shown, when it cannot be read. */
    private fun baseBook(): FiatBook? {
        if (state.known) return state.book
        val e = epoch()
        val r = openRecord(state.secretText)
        if (r is FiatAccess.Done) {
            publish(e) { it.copy(rate = r.value.current, book = r.value, known = true) }
            return r.value
        }
        fail(e, r)
        return null
    }

    /** Removes the rate: every fiat figure is hidden at once. Needs the typed secret. */
    fun remove(): Boolean {
        val base = baseBook() ?: return false
        val typed = state.codeText.trim()
        // only what the button names: the rate of the currency or unit on screen, never another one
        val key = when {
            typed.isEmpty() -> base.selected
            FiatCurrency.byCode(typed) != null && !state.customMode -> typed
            else -> FiatCurrency.CUSTOM_KEY
        }?.takeIf { it in base.rates } ?: return false
        return write(base.without(key))
    }

    private fun write(book: FiatBook): Boolean {
        val e = epoch()
        val r = guarded { store.writeBook(state.secretText, book) }
        if (r !is FiatAccess.Done) { fail(e, r); return false }
        return publish(e) { it.copy(rate = book.current, book = book, known = true, editing = false, codeText = "", customMode = false, rateTyped = false, rateText = "", secretText = "", error = null) }
    }

    private fun openRecord(secret: String): FiatAccess<FiatBook> = guarded { store.readBook(secret) }

    /** Any failure of the store, a full disk included, is "could not now": the rate on screen and on disk are as they were. */
    private fun <T> guarded(call: () -> FiatAccess<T>): FiatAccess<T> = try { call() } catch (e: Exception) { FiatAccess.Unavailable }

    private fun fail(epoch: Int, r: FiatAccess<*>) {
        publish(epoch) {
            when (r) {
                FiatAccess.WrongSecret -> it.copy(error = FiatError.WRONG_SECRET, secretText = "")
                is FiatAccess.Throttled -> it.copy(error = FiatError.THROTTLED, waitSeconds = r.waitSeconds, secretText = "")
                else -> it.copy(error = FiatError.UNAVAILABLE, secretText = "")
            }
        }
    }

    /** The fiat figure for [sats] beside a balance, a wallet, a history row or a request; null with no rate. The sign is ignored. */
    fun line(sats: Long, locale: Locale): FiatLine? =
        state.rate?.takeIf { it.displayable }?.let { FiatLine(it.figure(sats, locale), it.unitLabel, it.enteredOn, it.isOld(today()), "1 BSV = " + Fiat.formatRate(it.ratePerBsv, locale, it.decimals) + (if (it.unitLabel.isEmpty()) "" else " " + it.code)) }
}
