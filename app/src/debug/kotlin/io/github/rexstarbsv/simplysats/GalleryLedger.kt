// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.ledger.Notice

/** The gallery's scan: no network, a status the gallery sets so each note of the real scan can be looked at. */
class GalleryLedger : LedgerView {
    @Volatile var current: LedgerStatus = LedgerStatus(Notice.NONE, null, false)

    override fun status(walletId: String): LedgerStatus = current
    override fun refresh(walletId: String) {}
    override fun restore(walletId: String) {}
}
