// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

/**
 * How many wallets this phone may hold. It stops only the adding of a wallet: a phone that already holds more keeps every
 * wallet fully usable. The backup file holds the same number.
 */
object WalletLimit {
    const val MAX = 100
}
