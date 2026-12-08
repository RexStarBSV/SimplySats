// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.model.CodeCheck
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
        return r is FiatAccess.Done && publish(e) { it.copy(rate = r.value, known = true) }
    }

    /** The app locked: the rate is forgotten at once and every fiat figure is hidden. Any open or save under way is dropped when it ends. */
    fun lock() = synchronized(gate) {
        locks++
        update { FiatState() }
    }

    fun open(locale: Locale) = change {
        it.copy(editing = true, codeText = it.rate?.code.orEmpty(), rateText = it.rate?.let { r -> Fiat.typedForm(r.ratePerBsv, locale) }.orEmpty(), secretText = "", error = null)
    }

    fun close() = change { it.copy(editing = false, secretText = "", error = null) }
    fun setCode(text: String) = change { it.copy(codeText = text) }
    fun setRate(text: String) = change { it.copy(rateText = text, error = null) }
    fun setSecret(text: String) = change { it.copy(secretText = text, error = null) }

    /** Opens the record with the typed secret (after a fingerprint unlock, which gives the app no key), then shows what it holds. */
    fun show(locale: Locale) {
        val e = epoch()
        val r = openRecord(state.secretText)
        if (r is FiatAccess.Done) {
            publish(e) {
                it.copy(
                    rate = r.value, known = true, codeText = r.value?.code.orEmpty(),
                    rateText = r.value?.let { v -> Fiat.typedForm(v.ratePerBsv, locale) }.orEmpty(), secretText = "", error = null,
                )
            }
        } else fail(e, r)
    }

    /** What the fields say, read for [locale] (its decimal mark is accepted, and a dot where the dot does not group thousands). */
    fun draft(locale: Locale): FiatDraft = FiatDraft(Fiat.checkCode(state.codeText), Fiat.parseRate(state.rateText, locale))

    /** Keeps the typed rate, dated today, sealed with the typed secret. False (and nothing kept) when a field or the secret is not good. */
    fun save(locale: Locale): Boolean {
        val d = draft(locale)
        val code = (d.code as? CodeCheck.Ok)?.code ?: return false
        val rate = (d.rate as? RateCheck.Ok)?.rate ?: return false
        val kept = FiatRate(code, rate, today())
        return write(kept)
    }

    /** Removes the rate: every fiat figure is hidden at once. Needs the typed secret. */
    fun remove(): Boolean = write(null)

    private fun write(rate: FiatRate?): Boolean {
        val e = epoch()
        val r = guarded { store.write(state.secretText, rate) }
        if (r !is FiatAccess.Done) { fail(e, r); return false }
        return publish(e) { it.copy(rate = rate, known = true, editing = false, codeText = "", rateText = "", secretText = "", error = null) }
    }

    private fun openRecord(secret: String): FiatAccess<FiatRate?> = guarded { store.read(secret) }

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
        state.rate?.let { FiatLine(it.figure(sats, locale), it.code, it.enteredOn) }
}
