// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.data.OpenedSecrets
import io.github.rexstarbsv.simplysats.core.data.SecretOutcome
import io.github.rexstarbsv.simplysats.core.data.SecretSource
import io.github.rexstarbsv.simplysats.core.model.ColdLevel

/**
 * The opt-in print secrets from the real vault. The only way in is [Vault.withWordsAndAccount], which takes the typed
 * PIN or password (Argon2id, the throttle, no fingerprint path) and checks the 25th word against the wallet's account key.
 * Level 1 wallets only; a watch-only wallet or a level 2 or 3 wallet holds nothing to give.
 */
class VaultSecrets(private val vault: Vault) : SecretSource {
    override fun available(walletId: String): Boolean =
        vault.meta(walletId)?.let { it.level == ColdLevel.ONE && !it.watchOnly } == true

    override fun open(walletId: String, secret: String, passphrase: String): SecretOutcome {
        if (!available(walletId)) return SecretOutcome.Unavailable
        return when (val r = vault.withWordsAndAccount(walletId, secret, passphrase) { words, account ->
            OpenedSecrets(words.copyOf(), account.xprv().takeIf { passphrase.isEmpty() }?.toCharArray())
        }) {
            is VaultOutcome.Done -> SecretOutcome.Opened(r.value)
            VaultOutcome.WrongSecret -> SecretOutcome.Wrong
            is VaultOutcome.Throttled -> SecretOutcome.Throttled(r.waitSeconds)
            is VaultOutcome.Refused -> when {
                r.reason == Refusal.WRONG_25TH_WORD -> SecretOutcome.WrongPassphrase
                r.reason.storageProblem() != null -> SecretOutcome.CannotOpen(r.reason.storageProblem()!!)
                else -> SecretOutcome.Unavailable
            }
            is VaultOutcome.Invalid -> SecretOutcome.Wrong
        }
    }
}
