// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class BackupFreshnessTest {
    private val payee = BackupPayee("address", "1Alice", "Alice", null)
    private val note = BackupTxNote("a".repeat(64), "rent")
    private val frozen = BackupFrozenCoin("b".repeat(64), 1)

    private fun fp(book: List<BackupPayee> = listOf(payee), notes: List<BackupTxNote> = listOf(note),
                   frozenCoins: List<BackupFrozenCoin>? = listOf(frozen)) =
        MutableFingerprint(BackupFreshness.bookHash(book), BackupFreshness.notesHash(notes),
            frozenCoins?.let { BackupFreshness.frozenHash(it) })

    private fun markerOf(f: MutableFingerprint, height: Int? = 880_000, stamp: Long = 1_700_000_000_000L) =
        LastBackup(f.bookHash, f.notesHash, f.frozenHash, height, stamp)

    @Test
    fun `no marker reads as never`() {
        val s = BackupFreshness.state(fp(), null, clockTrusted = true)
        assertEquals(BackupFreshnessStatus.NEVER, s.status)
        assertNull(s.whenHeight); assertNull(s.whenStamp)
    }

    @Test
    fun `identical content reads as up to date`() {
        val cur = fp()
        val s = BackupFreshness.state(cur, markerOf(cur), clockTrusted = false)
        assertEquals(BackupFreshnessStatus.UP_TO_DATE, s.status)
        assertEquals(0, s.changedCategories)
        assertEquals(880_000, s.whenHeight)
    }

    @Test
    fun `each differing category is counted`() {
        val marker = markerOf(fp())
        val oneDiff = BackupFreshness.state(fp(book = listOf(BackupPayee("address", "1Bob", "Bob", null))), marker, false)
        assertEquals(BackupFreshnessStatus.CHANGED, oneDiff.status)
        assertEquals(1, oneDiff.changedCategories)
        val twoDiff = BackupFreshness.state(
            fp(book = listOf(BackupPayee("address", "1Bob", "Bob", null)), frozenCoins = emptyList()), marker, false)
        assertEquals(2, twoDiff.changedCategories)
    }

    @Test
    fun `an undo back to the backed-up content reads as up to date, not changed`() {
        val backed = listOf(BackupPayee("address", "1Alice", "Alice", null), BackupPayee("paymail", "bob@x", "Bob", "note"))
        val marker = markerOf(fp(book = backed))
        // add a payee, then remove it: a different intermediate, but the final content matches the backup (order-independent hash).
        val afterUndo = backed.reversed()
        val s = BackupFreshness.state(fp(book = afterUndo), marker, false)
        assertEquals(BackupFreshnessStatus.UP_TO_DATE, s.status)
    }

    @Test
    fun `an unreadable frozen set never reads as up to date`() {
        val marker = markerOf(fp())
        // frozen unknown now, book and notes still match: cannot confirm, so unconfirmed (never a false up-to-date).
        val unconfirmed = BackupFreshness.state(fp(frozenCoins = null), marker, false)
        assertEquals(BackupFreshnessStatus.UNCONFIRMED, unconfirmed.status)
        // frozen unknown now, but the book differs: that is a real change regardless of frozen.
        val changed = BackupFreshness.state(
            fp(book = listOf(BackupPayee("address", "1Bob", "Bob", null)), frozenCoins = null), marker, false)
        assertEquals(BackupFreshnessStatus.CHANGED, changed.status)
    }

    @Test
    fun `the date is shown only when the clock is trusted, the block height always`() {
        val cur = fp()
        val m = markerOf(cur, height = 880_123, stamp = 1_700_000_000_000L)
        assertNull(BackupFreshness.state(cur, m, clockTrusted = false).whenStamp)
        assertEquals(880_123, BackupFreshness.state(cur, m, clockTrusted = false).whenHeight)
        assertEquals(1_700_000_000_000L, BackupFreshness.state(cur, m, clockTrusted = true).whenStamp)
        assertEquals(880_123, BackupFreshness.state(cur, m, clockTrusted = true).whenHeight)
    }

    @Test
    fun `a label change moves the hash, a reorder does not`() {
        val a = listOf(BackupPayee("address", "1Alice", "Alice", null), BackupPayee("address", "1Bob", "Bob", null))
        assertEquals(BackupFreshness.bookHash(a), BackupFreshness.bookHash(a.reversed()))
        assertNotEquals(BackupFreshness.bookHash(a),
            BackupFreshness.bookHash(listOf(BackupPayee("address", "1Alice", "Alicia", null), BackupPayee("address", "1Bob", "Bob", null))))
    }
}
