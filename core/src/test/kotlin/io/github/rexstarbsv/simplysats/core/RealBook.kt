// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.WalletInfo

/**
 * The shipped address book ([LedgerHub]) over one test ledger, answering for every wallet of [env]. The sweep tests use it, so
 * the receive room, the peek, the reservation and its release that they run are the real ones, not a copy of them.
 */
fun realBook(env: TestEnv, wallet: WalletLedger, accountPubKey: ByteArray, xpub: String, store: LedgerStore): LedgerHub {
    val seals = object : SealProvider by InkanSealProvider() {                        // regtest addresses: the real seals take mainnet ones
        override fun address(address: String) = Seal("address", Hex.encode(Merkle.sha256d(address.toByteArray())))
    }
    return LedgerHub({ env.backend.wallets().map { WalletInfo(it.id, "Test", ColdLevel.THREE, seals.wallet(accountPubKey), true, true, 0, false) } },
        { xpub }, seals, store) { _, _ -> wallet }
}
