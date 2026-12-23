// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.upgrade

import io.github.rexstarbsv.simplysats.core.NOW
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.ledger.HeldCoin
import io.github.rexstarbsv.simplysats.core.ledger.LedgerState
import io.github.rexstarbsv.simplysats.core.ledger.OutRec

/**
 * What the rc4 candidate writes that earlier releases did not: the address book, the transaction notes, the frozen coins, the
 * Keep apart records and holds in the scan state, and the version 2 backup file that carries the three lists. The numbers here
 * are the ones gold/g12-upgrade/rc4-device.json and rc4-backup.age were made with; the build never regenerates those files.
 */
object Rc4Fixture {
    const val DEVICE = "rc4-device.json"
    const val BACKUP = "rc4-backup.age"

    val txE = "e1".repeat(32)
    val txOut = "e2".repeat(32)

    /** The first wallet's scan state of rc1 plus a held coin and the three Keep apart records: reserved, outgoing, lapsed. */
    fun ledgerState(): LedgerState = Rc1Fixture.ledgerState().copy(
        restorePending = true,
        held = listOf(HeldCoin(txE, 1, 20_000, 0, 3, 103, "-", NOW - 5_000_000L, WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG, false)),
        reserved = setOf(10L, 11L, 12L, 13L),
        outgoing = mapOf(
            10L to OutRec(txOut, NOW - 1_000_000L, listOf("${Rc1Fixture.txA}:0")),
            11L to OutRec(null, NOW - 500L, listOf("${Rc1Fixture.txD}:2")),
        ),
        lapsed = mapOf(12L to listOf("${Rc1Fixture.txB}:1")),
    )

    val addressBook = listOf(
        BackupPayee("address", "1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA", "Test words, first address", "public test words, never fund"),
        BackupPayee("paymail", "alice@example.org", "Alice", null),
    )
    val txNotes = listOf(BackupTxNote(Rc1Fixture.txA, "first deposit"), BackupTxNote(Rc1Fixture.txB, "rent"))
    val frozen = listOf(BackupFrozenCoin(Rc1Fixture.txA, 0), BackupFrozenCoin(Rc1Fixture.txD, 2))
}
