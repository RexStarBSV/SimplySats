// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.WatchOnly
import io.github.rexstarbsv.simplysats.core.backup.BackupCandidate
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupVault
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.backup.Collected
import io.github.rexstarbsv.simplysats.core.backup.CollectOutcome
import io.github.rexstarbsv.simplysats.core.backup.PaperShape
import io.github.rexstarbsv.simplysats.core.data.SealProvider
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.print.SheetInput

/**
 * The records of the backup file from the real vault. The words of a level 1 wallet come out behind one check of the
 * typed PIN or password (no fingerprint path). A wallet with a 25th word goes in without it and without a seal code.
 * Level 2 and 3 wallets hold no words on the phone, so they go in as watch records; a level 2 record also carries its word count and 25th-word bit.
 */
class VaultBackup(
    private val vault: Vault,
    private val seals: SealProvider,
    /** The current receive address of a wallet, or null to use the first address of the account. */
    private val receive: (walletId: String) -> String? = { null },
    /** Whether no receive address may be given out now (a sweep is on its way): the sheet then has no receive card, never a destination of the sweep. */
    private val waiting: (walletId: String) -> Boolean = { false },
) : BackupVault {
    private fun sheetOf(m: WalletMeta, created: String): SheetInput {
        val address = receive(m.id) ?: if (waiting(m.id)) null else WatchOnly.receiveAddress(m.xpub, 0, Address.P2PKH_MAINNET)
        return SheetInput(
            walletName = m.name, wordCount = if (words(m)) m.wordCount else 0, passphraseUsed = m.uses25thWord, created = created,
            xpub = m.xpub, receiveAddress = address, walletSeal = seals.wallet(m.accountPub), addressSeal = address?.let { seals.address(it) },
        )
    }

    private fun words(m: WalletMeta) = m.level == ColdLevel.ONE && !m.watchOnly

    /** A level 2 wallet carries the word count and the 25th-word bit its paper spend asks. Never a word. */
    private fun shapeOf(m: WalletMeta): PaperShape? =
        if (m.level == ColdLevel.TWO && !m.watchOnly && m.wordCount in BackupFormat.WORD_COUNTS) PaperShape(m.wordCount, m.uses25thWord) else null

    /** Oldest first, then by name, so the file lists the wallets in the same order every time. */
    private fun ordered(l: List<WalletMeta>) = l.sortedWith(compareBy({ it.createdMillis }, { it.name }))

    override fun candidates(): List<BackupCandidate> = ordered(vault.list().wallets).map { m ->
        BackupCandidate(m.id, m.name, m.level, if (words(m)) BackupKind.WORDS else BackupKind.WATCH, m.uses25thWord, seals.wallet(m.accountPub))
    }

    override fun collect(secret: String, ids: List<String>): CollectOutcome {
        val metas = ordered(vault.list().wallets.filter { it.id in ids })
        if (metas.size != ids.size) return CollectOutcome.Unavailable
        val open = metas.filter { words(it) }.map { it.id }
        return when (val r = vault.revealMany(open, secret)) {
            is VaultOutcome.Done -> try { CollectOutcome.Done(
                metas.map { m ->
                    val anchor = seals.wallet(m.accountPub).anchor
                    val created = BackupFormat.isoDate(m.createdMillis)
                    val w = if (words(m)) {
                        val joined = r.value.getValue(m.id)
                        BackupWallet(m.name, m.level.number, BackupKind.WORDS, joined, m.wordCount, m.uses25thWord, null,
                            if (m.uses25thWord) null else seals.wallet(m.accountPub).code, created)
                    } else {
                        BackupWallet(m.name, m.level.number, BackupKind.WATCH, null, 0, false, m.xpub,
                            if (m.level == ColdLevel.TWO && m.uses25thWord) null else seals.wallet(m.accountPub).code, created, shapeOf(m))
                    }
                    Collected(m.id, w, anchor, sheetOf(m, created))
                },
            ) } catch (e: RuntimeException) {
                // Nothing was handed over: zero every phrase opened, then fail as before.
                r.value.values.forEach { it.fill('\u0000') }
                throw e
            }
            VaultOutcome.WrongSecret -> CollectOutcome.Wrong
            is VaultOutcome.Throttled -> CollectOutcome.Throttled(r.waitSeconds)
            is VaultOutcome.Refused -> r.reason.storageProblem()?.let { CollectOutcome.CannotOpen(it) } ?: CollectOutcome.Unavailable
            is VaultOutcome.Invalid -> CollectOutcome.Wrong
        }
    }
}
