// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.print.SheetInput
import io.github.rexstarbsv.simplysats.core.backup.BackupCandidate
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupVault
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.backup.CollectOutcome
import io.github.rexstarbsv.simplysats.core.backup.Collected
import io.github.rexstarbsv.simplysats.core.model.ColdLevel

/**
 * Three public test wallets for the debug gallery and the view model tests: words, a 25th word wallet, and a watch-only one.
 * The records are real (the seals match the words), so a whole export can run against them. It holds no secret.
 */
class FakeBackupFiles(private val seals: SealProvider, private val clock: () -> Long, private val lock: AppLock? = null) : BackupVault {
    private val w12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val w24 = "legal winner thank year wave sausage worth useful legal winner thank year " +
        "wave sausage worth useful legal winner thank year wave sausage worth title"

    private fun sealOf(words: String) = seals.wallet(Keygen.account(words, "").pubKey)
    private fun sealOfPass(words: String, pass: String) = seals.wallet(Keygen.account(words, pass).pubKey)

    override fun candidates(): List<BackupCandidate> = listOf(
        BackupCandidate("g1", "Everyday", ColdLevel.ONE, BackupKind.WORDS, false, sealOf(w12)),
        BackupCandidate("g2", "With 25th word", ColdLevel.ONE, BackupKind.WORDS, true, sealOfPass(w24, "river")),
        BackupCandidate("g3", "Signer watch", ColdLevel.THREE, BackupKind.WATCH, false, sealOf(w24)),
    )

    override fun collect(secret: String, ids: List<String>): CollectOutcome {
        if (lock != null && lock.verify(secret) != UnlockResult.Ok) return CollectOutcome.Wrong
        val date = BackupFormat.isoDate(clock())
        fun sheet(name: String, count: Int, pass: String?, words: String, seal: Seal): SheetInput {
            val xpub = Keygen.account(words, pass ?: "").xpub()
            val address = WatchOnly.receiveAddress(xpub, 0, Address.P2PKH_MAINNET)
            return SheetInput(name, count, pass != null, date, xpub, address, seal, seals.address(address))
        }
        val all = mapOf(
            "g1" to Collected("g1", BackupWallet("Everyday", 1, BackupKind.WORDS, w12.toCharArray(), 12, false, null, sealOf(w12).code, date), sealOf(w12).anchor,
                sheet("Everyday", 12, null, w12, sealOf(w12))),
            "g2" to Collected("g2", BackupWallet("With 25th word", 1, BackupKind.WORDS, w24.toCharArray(), 24, true, null, null, date), sealOfPass(w24, "river").anchor,
                sheet("With 25th word", 24, "river", w24, sealOfPass(w24, "river"))),
            "g3" to Collected("g3", BackupWallet("Signer watch", 3, BackupKind.WATCH, null, 0, false, Keygen.account(w24, "").xpub(), sealOf(w24).code, date), sealOf(w24).anchor,
                sheet("Signer watch", 0, null, w24, sealOf(w24))),
        )
        return CollectOutcome.Done(ids.mapNotNull { all[it] })
    }
}
