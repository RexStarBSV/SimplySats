// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.model.FiatAccess
import io.github.rexstarbsv.simplysats.core.model.FiatBook
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore

/** The fiat rate over the real vault: sealed under the lock key, opened and changed only with the typed PIN or password. */
class VaultFiat(private val vault: Vault) : FiatRateStore {
    override fun read(secret: String): FiatAccess<FiatRate?> = answer { vault.readFiat(secret) }

    override fun write(secret: String, rate: FiatRate?): FiatAccess<Unit> = answer { vault.writeFiat(secret, rate) }

    override fun readBook(secret: String): FiatAccess<FiatBook> = answer { vault.readFiatBook(secret) }

    override fun writeBook(secret: String, book: FiatBook): FiatAccess<Unit> = answer { vault.writeFiatBook(secret, book) }

    /** A full disk or any other fault is "not now": the rate stays hidden or as it was, and nothing is thrown. */
    private fun <T> answer(call: () -> VaultOutcome<T>): FiatAccess<T> = try { convert(call()) } catch (e: Exception) { FiatAccess.Unavailable }

    private fun <T> convert(r: VaultOutcome<T>): FiatAccess<T> = when (r) {
        is VaultOutcome.Done -> FiatAccess.Done(r.value)
        VaultOutcome.WrongSecret -> FiatAccess.WrongSecret
        is VaultOutcome.Throttled -> FiatAccess.Throttled(r.waitSeconds)
        else -> FiatAccess.Unavailable
    }
}
